import Foundation

/**
 * Loading pallets into the trailer: floor positions, double stacks, the two planning modes,
 * replanning around what is already loaded, and the loader's confirmations.
 *
 * The loading unit here is the pallet. Each pallet goes to the engine as one piece of freight
 * with its outline and gross weight, so the trailer is planned by the same engine, under the same
 * rules, as a box-level plan, and every result goes through the same two independent checks
 * (`Planner.buildPlan`).
 *
 * Double stacks are decided here, before the engine runs, because "the upper pallet is short
 * enough" is not a reason to stack. A pair is formed only when the checks in `pairCheck`
 * pass; the engine then places the pair as one column, and the finished plan is re-checked with
 * the two pallets as separate units (the lower one carrying the upper one's weight). A pair is
 *
 * - verified: both gross weights are known and someone stated, or the boxes' ratings and
 *   a confirmed arrangement show, that the lower pallet carries the upper one;
 * - forecast: one of the two is not built yet; the figures are estimates;
 * - unverified: information is missing. Not used unless the user allows unverified
 *   stacks, and then shown as unverified everywhere.
 *
 * Nothing here marks a pallet as loaded. That takes `aConfirmLoad`: the loader names the
 * pallet (label or barcode) and says it is on the trailer, as planned or somewhere else.
 */
enum LoadPlan {

    /** Centimetres an upper pallet may be larger than the one it stands on. */
    static let FIT_TOL = 2.5
    static let REAL: JList<String> = JList<String>.of("loaded", "ready")
    static let KIND_LABELS: JMap<String, String> = kindLabels()

    private static func kindLabels() -> JMap<String, String> {
        let m = JMap<String, String>()
        m.put("loaded", "Loaded")
        m.put("ready", "Packed, ready to load")
        m.put("in_packing", "Still in packing")
        m.put("forecast", "Proposed future pallet")
        return m
    }

    /** The forecasts worked out so far, by a fingerprint of the boxes they were made from. */
    static let FORECASTS = JMap<String, Palletize.Arranged>()

    // PORT: Java's `synchronized (FORECASTS)`.
    private static let FORECASTS_LOCK = NSLock()

    // ------------------------------------------------------------------------ types and hooks

    /** A pallet that stays exactly where it is in the next layout: the unit, its freight line and its row. */
    final class Kept {
        let unit: PyDict
        let line: PyDict
        let row: PyDict

        init(_ unit: PyDict, _ line: PyDict, _ row: PyDict) {
            self.unit = unit
            self.line = line
            self.row = row
        }
    }

    /** What `match` found: the pairs, and the pallets that could not be verified for stacking. */
    final class Matched {
        let pairs: PyList
        let unverified: PyList

        init(_ pairs: PyList, _ unverified: PyList) {
            self.pairs = pairs
            self.unverified = unverified
        }
    }

    /** The best layout, the pallets that could not be verified for stacking, and notes. */
    final class Best {
        let best: Layout
        let unverified: PyList
        let notes: JList<String>

        init(_ best: Layout, _ unverified: PyList, _ notes: JList<String>) {
            self.best = best
            self.unverified = unverified
            self.notes = notes
        }
    }

    /** A fingerprint of what a plan was made from, and the figures it was taken of. */
    final class Fingerprint {
        let digest: String
        let snapshot: PyDict

        init(_ digest: String, _ snapshot: PyDict) {
            self.digest = digest
            self.snapshot = snapshot
        }
    }

    /** A number to maximise second when layouts are compared: the freight a later phase still fits. */
    // PORT: both are marked `throws`, so that whatever gives the number may call the planner.
    protocol Then {
        func fit(_ result: Layout) throws -> Int

        /** The most `fit` can give. */
        func total() throws -> Int
    }

    /** One attempt at loading: the checked plan and, per unit, where it went. */
    final class Layout {
        // PORT: in Java these fields are null until `layout` has set them; here they start empty.
        var plan: PyDict = PyDict()
        /** The unit of each line of the plan. */
        var units: PyList = PyList()
        /** By label: `index`, `tier`, `on`, `under`, `stack`, `stack_reasons`, `unplaced`. */
        var info: JMap<String, PyDict> = JMap<String, PyDict>()
        var pairs: PyList = PyList()
        /** How many of the asked units have a place, and the volume of their boxes. */
        var placed: Int = 0
        // PORT: a Java `Number` (null until `bestLayout` has set it): an `Int`, a `JBigInt` or a `Double`.
        var volume: Any = 0
        var then: Int = 0
        var later: Layout? = nil

        init() {
        }
    }

    /** The search for floor positions, as this class calls it. */
    // PORT: a functional interface; Java's `planner.plan(...)` is `try planner(...)`.
    typealias TruckPlanner = (PyDict, PyList, PyDict, Planner.Progress?, PyList?) throws -> PyDict

    static var planner: TruckPlanner = { truck, lines, settings, progress, keepRows in
        return try LoadPlan.planTruck(truck, lines, settings, progress, keepRows)
    }

    /** The clock for run times. */
    static var perf: () throws -> Double = {
        return try Py.perfCounter()
    }

    /** Ten hex digits for the id of a new plan. */
    static var ids: () -> String = {
        return LoadPlan.randomHex()
    }

    static func planTruck(_ truck: PyDict, _ lines: PyList, _ settings: PyDict, _ progress: Planner.Progress?,
                          _ keepRows: PyList?) throws -> PyDict {
        return try Planner.planTruck(truck, lines, settings, progress, 1, nil, "", "", keepRows, 20240601)
    }

    static func randomHex() -> String {
        return jRandomHex().jSubstring(0, 10)
    }

    // ------------------------------------------------------------------------ small helpers
    private static func d(_ v: Any?) throws -> Double {
        return try Py.f(v)
    }

    /** A value a record must have: there is no going on without it. */
    private static func need(_ m: PyDict, _ key: String) throws -> Any? {
        if !m.containsKey(key) {
            throw Values.Refused("no " + key)
        }
        return m.get(key)
    }

    private static func index(_ v: Any?) throws -> Int {
        return try Py.i(v)
    }

    private static func plural(_ n: Int) -> String {
        return n != 1 ? "s" : ""
    }

    /** The smallest of the values that are there, the first of equals; null when there is none. */
    private static func smallest(_ values: PyList) throws -> Any? {
        var best: Any? = nil
        for v in values {
            if try v != nil && (best == nil || Values.lt(v, best)) {
                best = v
            }
        }
        return best
    }

    private static func sortedTexts(_ values: JSet<String>) -> PyList {
        let out = JList<String>(values.items())
        out.sort { a, b in Json.compareCodePoints(a, b) }
        return objects(out)
    }

    private static func byNumber(_ a: Any?, _ b: Any?) throws -> Int {
        if try Values.lt(a, b) {
            return -1
        }
        if try Values.lt(b, a) {
            return 1
        }
        return 0
    }

    private static func byStep(_ rows: PyList) throws -> PyList {
        let out = PyList(rows)
        try out.sort { a, b in
            let p = try Py.map(a)
            let q = try Py.map(b)
            return try LoadPlan.byNumber(p.get("step"), q.get("step"))
        }
        return out
    }

    private static func unique(_ texts: JList<String>) -> PyList {
        return objects(JSet<String>(texts).toList())
    }

    private static func pick(_ from: PyDict, _ keys: String...) throws -> PyDict {
        let out = PyDict()
        for k in keys {
            out.put(k, try need(from, k))
        }
        return out
    }

    private static func unitsOf(_ record: PyDict?) throws -> PyList {
        if !Py.truthy(record) || !record!.containsKey("units") {
            return PyList()
        }
        return try Py.list(record!.get("units"))
    }

    private static func quantity(_ line: PyDict) throws -> Int {
        let q = line.get("quantity")
        var number = Py.isNumber(q)
        if number && Py.isFloat(q) {
            number = try !Py.f(q).isNaN
        }
        let truth = jValue(q) is Bool
        if !(number || truth) {
            return 0
        }
        if try !Values.gt(q, 0) {
            return 0
        }
        let n = try Values.toInt(q)
        if n is JBigInt {
            return Int.max
        }
        return try Py.i(n)
    }

    // PORT: helper. Java's `new ArrayList<Object>(texts)`: a list of texts as a list of document values.
    private static func objects(_ texts: JList<String>) -> PyList {
        let out = PyList()
        for t in texts {
            out.add(t)
        }
        return out
    }

    // PORT: helper. Java's `map.get(key)` and `map.containsKey(key)` of a map with text keys, asked
    // with a value of any kind: only a text can be one of its keys.
    private static func lookup<V>(_ m: JMap<String, V>, _ key: Any?) -> V? {
        guard let k = jValue(key) as? String else {
            return nil
        }
        return m.get(k)
    }

    // PORT: helper. Java's `"text".equals(value)`: the value is this very text.
    private static func isText(_ v: Any?, _ text: String) -> Bool {
        guard let s = jValue(v) as? String else {
            return false
        }
        return s == text
    }

    // PORT: helper. The place of null among the members of a set of document values.
    private struct NoValue: Hashable {
    }

    // PORT: helper. A document value as a member of Java's `Set<Object>` or a key of `Map<Object, V>`
    // (labels, steps, codes). Java tells the whole number 1 from the float 1.0 there; Swift's
    // `AnyHashable` does not. Labels are texts and steps whole numbers, so it does not show.
    private static func hashed(_ v: Any?) -> AnyHashable {
        guard let x = jValue(v) else {
            return AnyHashable(NoValue())
        }
        if let h = x as? AnyHashable {
            return h
        }
        return AnyHashable(ObjectIdentifier(x as AnyObject))
    }

    // PORT: helper. The document value of a key made by `hashed`.
    private static func unhashed(_ k: AnyHashable) -> Any? {
        if k.base is NoValue {
            return nil
        }
        return k.base
    }

    // ------------------------------------------------------------------------------- the units
    private static func stop(_ project: PyDict, _ palletView: PyDict) throws -> Any? {
        let byId = try Warehouse.linesById(project)
        let stops = PyList()
        for c in try Py.maps(palletView.get("contents")) {
            stops.add(try need(lineOf(byId, c.get("line_id")), "delivery_stop"))
        }
        return try smallest(stops)
    }

    private static func lineOf(_ byId: JMap<String, PyDict>, _ lineId: Any?) throws -> PyDict {
        let line: PyDict? = lookup(byId, lineId)
        if line == nil {
            throw Values.Refused("no line " + (try Values.repr(lineId)))
        }
        return line!
    }

    /**
     * The pallet this one stands on when it reaches the trailer: a stack already built, or one of
     * an approved stacking of whole pallets (stacks are built and banded before loading).
     */
    static func standsOn(_ project: PyDict, _ pallet: PyDict) throws -> Any? {
        if Py.truthy(pallet.get("stacked_on")) {
            return pallet.get("stacked_on")
        }
        for c in try Py.maps(project.get("consolidations")) {
            if Py.eq(c.get("status"), "approved") && Py.eq(c.get("kind"), "stack") {
                for t in try Py.maps(c.get("transfers")) {
                    if try Warehouse.keyOf(t.get("from")) == Warehouse.keyOf(pallet.get("label")) {
                        return t.get("to")
                    }
                }
            }
        }
        return nil
    }

    static func unit(_ project: PyDict, _ pallet: PyDict, _ v: PyDict, _ kind: String) throws -> PyDict {
        let cap = try Palletize.stackCapacity(project, pallet, v)
        let out = PyDict()
        out.put("label", pallet.get("label"))
        out.put("kind", kind)
        out.put("forecast", kind == "in_packing" || kind == "forecast")
        out.put("l", v.get("length_cm"))
        out.put("w", v.get("width_cm"))
        out.put("h", v.get("height_cm"))
        out.put("dims_source", v.get("dims_source"))
        out.put("gross_kg", v.get("gross_kg"))
        out.put("weight_status", v.get("weight_status"))
        out.put("destination", v.get("destination"))
        out.put("stop", try stop(project, v))
        out.put("categories", v.get("categories"))
        out.put("capacity", cap)
        out.put("may_top", pallet.get("may_top"))
        out.put("boxes", v.get("boxes"))
        out.put("product_volume_m3", v.get("product_volume_m3"))
        out.put("more_expected", v.get("more_expected"))
        out.put("fits", v.get("fits"))
        out.put("loaded", pallet.get("loaded"))
        out.put("stacked_on", try standsOn(project, pallet))
        return out
    }

    private final class Future {
        let units: PyList
        let notes: JList<String>

        init(_ units: PyList, _ notes: JList<String>) {
            self.units = units
            self.notes = notes
        }
    }

    private static let MEMO_FIELDS: JList<String> = JList<String>.of("length_cm", "width_cm", "height_cm", "weight_kg", "rotation",
            "allowed_up", "stackable", "fragile", "max_load_kg", "max_stack", "category")

    /**
     * Pallets that do not exist yet, for the boxes that are on no pallet: built by the engine from
     * the freight list, per destination. Forecasts, and labelled as such.
     */
    private static func futurePallets(_ project: PyDict) throws -> Future {
        let on = try Warehouse.onPallets(project)
        let s = try Py.map(project.get("pallet_settings"))
        let byId = try Warehouse.linesById(project)
        // PORT: Java's `Map<Palletize.Group, Map<String, Long>>`. The boxes of a group (line id to
        // count) are kept as a document, so that they can be handed to `Palletize.arrange`, which
        // takes a map of any kind of count (`Map<String, ?>`).
        let groups = JMap<Palletize.Group, PyDict>()
        let notes = JList<String>()
        var skipped = 0
        for line in try Py.maps(project.get("lines")) {
            let held: Int? = lookup(on, line.get("id"))
            let free = try quantity(line) - (held == nil ? 0 : held!)
            if free <= 0 {
                continue
            }
            if try !Planner.plannable(line) {
                skipped += free
                continue
            }
            let group = try Palletize.groupOf(project, line)
            let boxesOfGroup = groups.computeIfAbsent(group) { _ in PyDict() }
            boxesOfGroup.put(try Py.s(line.get("id")), free)
        }
        if skipped != 0 {
            var note = String(skipped) + " box" + (skipped != 1 ? "es have" : " has")
            note += " no usable dimensions and no pallet: " + "not part of the forecast."
            notes.add(note)
        }
        let base = try Warehouse.baseOf(project, Py.dict("base", nil))
        let out = PyList()
        var n = 0
        let loose = PyList()
        let order = JList<Palletize.Group>(groups.keySet())
        try order.sort { a, b in try a.compareTo(b) }
        for g in order {
            // the same boxes give the same forecast: remembered, because every change of the
            // project asks for it again
            let contents: PyDict = try jNeed(groups.get(g))
            let keys = JList<String>(contents.keySet())
            keys.sort { a, b in Json.compareCodePoints(a, b) }
            let rows = PyList()
            for k in keys {
                let fields = PyList()
                for f in MEMO_FIELDS {
                    fields.add(try need(jNeed(byId.get(k)), f))
                }
                rows.add(Py.listOf(k, contents.get(k), fields))
            }
            let memoOf = try Py.listOf(rows, base, need(s, "separation_rules"), project.get("settings"))
            let memo = try Planner.sha1(Json.dumps(memoOf, Json.style().sortKeys()))
            var got: Palletize.Arranged? = nil
            FORECASTS_LOCK.lock()
            got = FORECASTS.get(memo)
            FORECASTS_LOCK.unlock()
            if got == nil {
                do {
                    // PORT: Java allows 0.6 s. A slower device does not get through all arrangements in that
                    // time, ends with other forecast pallets, and `review` then says that the freight changed
                    // although nothing did. The search ends by itself; with this much time it does so on
                    // every device, with the same pallets.
                    got = try Palletize.arrange(project, base, contents, nil, 10)
                } catch is Warehouse.WarehouseError {
                    continue
                }
                FORECASTS_LOCK.lock()
                FORECASTS.put(memo, got!)
                while FORECASTS.size() > 64 {
                    FORECASTS.remove(FORECASTS.keySet()[0])
                }
                FORECASTS_LOCK.unlock()
            }
            for x in try Py.maps(got!.left) {
                let line = try lineOf(byId, x.get("line_id"))
                let count = try Py.i(x.get("count"))
                var k = 0
                while k < count {
                    loose.add(try looseUnit(line, loose.size() + 1))
                    k += 1
                }
            }
            for u in try Py.maps(got!.pallets) {
                n += 1
                let boxes = try Py.list(u.get("boxes"))
                let m = try Palletize.measure(project, base, boxes)
                let cap = try Palletize.derivedCapacity(project, base, boxes, d(s.get("min_top_coverage")))
                let counts = try Py.map(u.get("counts"))
                let lines = PyList()
                for k in counts.keySet() {
                    lines.add(try lineOf(byId, k))
                }
                let contentRows = PyList()
                for e in counts.entrySet() {
                    let line: PyDict = try jNeed(byId.get(e.key))
                    contentRows.add(Py.dict("line_id", e.key, "count", e.value, "sku", line.get("sku"),
                            "name", line.get("name")))
                }
                let kg: Double? = cap.kg
                let capacity = PyDict()
                capacity.put("kg", kg)
                capacity.put("status", kg != nil && kg! == 0 ? "no" : "unverified")
                capacity.put("reason", cap.why)
                let arrangement = Py.dict("boxes", u.get("boxes"), "space", u.get("space"))
                let made = PyDict()
                made.put("label", "FUT-" + jPad(n, 3))
                made.put("kind", "forecast")
                made.put("forecast", true)
                made.put("l", u.get("length_cm"))
                made.put("w", u.get("width_cm"))
                made.put("h", u.get("height_cm"))
                made.put("dims_source", "forecast")
                made.put("gross_kg", m.get("gross_kg"))
                made.put("weight_status", m.get("gross_kg") != nil ? "known" : "partial")
                made.put("destination", try oneDestination(lines))
                made.put("stop", try smallestStop(lines))
                made.put("categories", try categoriesOf(lines))
                made.put("capacity", capacity)
                made.put("may_top", true)
                made.put("boxes", m.get("boxes"))
                made.put("product_volume_m3", m.get("product_volume_m3"))
                made.put("more_expected", 0)
                made.put("fits", true)
                made.put("loaded", nil)
                made.put("contents", contentRows)
                made.put("arrangement", arrangement)
                out.add(made)
            }
        }
        if !loose.isEmpty() {
            let skus = JSet<AnyHashable>()
            for u in try Py.maps(loose) {
                let first = try Py.map(Py.list(u.get("contents")).getChecked(0))
                skus.add(hashed(first.get("line_id")))
            }
            var note = String(loose.size()) + " unit" + plural(loose.size()) + " of "
            note += String(skus.size()) + " SKU" + plural(skus.size())
            note += " fit on no pallet of the project's pallet type: planned as loose freight, each by its own size and "
            note += "stacking rules."
            notes.add(note)
        }
        out.addAll(loose)
        return Future(out, notes)
    }

    /** The one destination of these lines, or nothing when there are several or none. */
    private static func oneDestination(_ lines: PyList) throws -> Any? {
        let dests = JSet<AnyHashable>()
        for x in try Py.maps(lines) {
            if !isText(x.get("destination"), "") {
                dests.add(hashed(x.get("destination")))
            }
        }
        return dests.size() == 1 ? unhashed(dests.items()[0]) : ""
    }

    private static func smallestStop(_ lines: PyList) throws -> Any? {
        let stops = PyList()
        for x in try Py.maps(lines) {
            stops.add(x.get("delivery_stop"))
        }
        return try smallest(stops)
    }

    private static func categoriesOf(_ lines: PyList) throws -> PyList {
        let found = JSet<String>()
        for x in try Py.maps(lines) {
            if !isText(x.get("category"), "") {
                found.add(try Py.s(x.get("category")))
            }
        }
        return sortedTexts(found)
    }

    /**
     * One piece of freight that goes on the trailer without a pallet, because it fits on none:
     * planned by its own size and by its own stacking rules as the manifest gives them. Loose
     * pieces may stand on other loose pieces when their lines allow it; never on or under a pallet.
     */
    static func looseUnit(_ line: PyDict, _ n: Int) throws -> PyDict {
        let volume = try d(line.get("length_cm")) * d(line.get("width_cm")) * d(line.get("height_cm")) / 1e6
        let capacity: PyDict
        if !Py.truthy(line.get("stackable")) || (Py.truthy(line.get("fragile")) && line.get("max_load_kg") == nil) {
            capacity = Py.dict("kg", 0.0, "status", "no", "reason", "The manifest allows nothing on top of this piece.")
        } else if line.get("max_load_kg") != nil {
            capacity = Py.dict("kg", line.get("max_load_kg"), "status", "verified",
                    "reason", "Supported weight entered on the manifest.")
        } else {
            let reason = "Marked stackable, but how much it can carry is not entered: only pieces that are not "
                    + "heavier are set on it. Not a validated stack."
            capacity = Py.dict("kg", nil, "status", "unverified", "reason", reason)
        }
        let out = PyDict()
        out.put("label", "LOOSE-" + jPad(n, 3))
        out.put("kind", "forecast")
        out.put("forecast", true)
        out.put("loose", true)
        out.put("l", line.get("length_cm"))
        out.put("w", line.get("width_cm"))
        out.put("h", line.get("height_cm"))
        out.put("dims_source", "manifest")
        out.put("gross_kg", line.get("weight_kg"))
        out.put("weight_status", line.get("weight_kg") != nil ? "known" : "partial")
        out.put("destination", line.get("destination"))
        out.put("stop", line.get("delivery_stop"))
        out.put("categories", Py.truthy(line.get("category")) ? Py.listOf(line.get("category")) : PyList())
        out.put("capacity", capacity)
        out.put("rules", try pick(line, "stackable", "max_stack", "max_load_kg", "max_stack_height_cm", "fragile",
                "floor_only", "rotation", "allowed_up"))
        out.put("may_top", false)
        out.put("boxes", 1)
        out.put("product_volume_m3", Py.round(volume, 6))
        out.put("more_expected", 0)
        out.put("fits", true)
        out.put("loaded", nil)
        out.put("contents", Py.listOf(Py.dict("line_id", line.get("id"), "count", 1, "sku", line.get("sku"),
                "name", line.get("name"))))
        out.put("arrangement", nil)
        return out
    }

    private final class Consolidated {
        let changing: PyDict
        let units: PyList
        let notes: JList<String>

        init(_ changing: PyDict, _ units: PyList, _ notes: JList<String>) {
            self.changing = changing
            self.units = units
            self.notes = notes
        }
    }

    /**
     * What approved consolidations that are not carried out yet mean for a plan: the pallets they
     * change (label key to consolidation id), the pallets they will leave behind as units
     * (forecasts: they do not exist until the transfers are confirmed), and notes.
     */
    private static func consolidated(_ project: PyDict) throws -> Consolidated {
        let s = try Py.map(project.get("pallet_settings"))
        let byId = try Warehouse.linesById(project)
        let changing = PyDict()
        let units = PyList()
        let notes = JList<String>()
        var proposed = 0
        for c in try Py.maps(project.get("consolidations")) {
            if Py.eq(c.get("status"), "proposed") {
                proposed += 1
            }
            if !Py.eq(c.get("status"), "approved") || Py.eq(c.get("kind"), "stack") {
                if Py.eq(c.get("status"), "approved") {
                    notes.add("An approved stacking of whole pallets is shown as it will reach the trailer: built and "
                            + "banded before loading. Confirm the stacks as built before they are loaded.")
                }
                continue
            }
            let wanted = JSet<String>()
            for x in try Py.list(c.get("labels")) {
                wanted.add(try Warehouse.keyOf(x))
            }
            let sources = PyList()
            var anyLoaded = false
            for p in try Py.maps(project.get("pallets")) {
                if try wanted.contains(Warehouse.keyOf(p.get("label"))) {
                    sources.add(p)
                    if Py.truthy(p.get("loaded")) {
                        anyLoaded = true
                    }
                }
            }
            if sources.isEmpty() || anyLoaded {
                continue
            }
            let base = try Warehouse.baseOf(project, Py.map(sources.get(0)))
            var made = 0
            let results = try Py.list(c.get("result"))
            for r in try Py.maps(results) {
                if try Py.truthy(need(r, "unchanged")) || !Py.truthy(r.get("arrangement")) {
                    continue
                }
                let arrangement = try Py.map(r.get("arrangement"))
                let boxes = try Py.list(need(arrangement, "boxes"))
                let m: PyDict = try Py.truthy(r.get("metrics")) ? Py.map(r.get("metrics"))
                        : Palletize.measure(project, base, boxes)
                let cap = try Palletize.derivedCapacity(project, base, boxes, d(s.get("min_top_coverage")))
                let lines = PyList()
                let contents = PyList()
                for x in try Py.maps(r.get("contents")) {
                    if let line = lookup(byId, x.get("line_id")) {
                        lines.add(line)
                    }
                    contents.add(PyDict(x))
                }
                let kg: Double? = cap.kg
                let capacity = PyDict()
                capacity.put("kg", kg)
                capacity.put("status", kg != nil && kg! == 0 ? "no" : "unverified")
                capacity.put("reason", cap.why)
                let space: Any? = Py.truthy(arrangement.get("space")) ? arrangement.get("space") : PyDict()
                let unit = PyDict()
                unit.put("label", r.get("label"))
                unit.put("kind", "forecast")
                unit.put("forecast", true)
                unit.put("consolidation", c.get("id"))
                unit.put("l", r.get("length_cm"))
                unit.put("w", r.get("width_cm"))
                unit.put("h", r.get("height_cm"))
                unit.put("dims_source", "proposed")
                unit.put("gross_kg", m.get("gross_kg"))
                unit.put("weight_status", m.get("gross_kg") != nil ? "known" : "partial")
                unit.put("destination", try oneDestination(lines))
                unit.put("stop", try smallestStop(lines))
                unit.put("categories", try categoriesOf(lines))
                unit.put("capacity", capacity)
                unit.put("may_top", true)
                unit.put("boxes", m.get("boxes"))
                unit.put("product_volume_m3", m.get("product_volume_m3"))
                unit.put("more_expected", 0)
                unit.put("fits", true)
                unit.put("loaded", nil)
                unit.put("contents", contents)
                unit.put("arrangement", Py.dict("boxes", boxes, "space", space))
                units.add(unit)
                made += 1
            }
            let unchanged = JSet<String>()
            for r in try Py.maps(results) {
                if Py.truthy(r.get("unchanged")) {
                    unchanged.add(try Warehouse.keyOf(r.get("label")))
                }
            }
            for p in try Py.maps(sources) {
                if try !unchanged.contains(Warehouse.keyOf(p.get("label"))) {
                    changing.put(try Warehouse.keyOf(p.get("label")), c.get("id"))
                }
            }
            let labelCount = try Py.list(c.get("labels")).size()
            var note = "Approved consolidation of " + String(labelCount) + " pallets into "
            note += String(results.size())
            note += ": planned as it will be after the transfers (" + String(made) + " rebuilt pallet" + plural(made)
            note += " as forecasts). Those pallets can be loaded once the transfers are confirmed."
            notes.add(note)
        }
        if proposed != 0 {
            var note = String(proposed) + " consolidation proposal" + (proposed != 1 ? "s are" : " is")
            note += " not approved: the pallets " + "are planned as they are now. Approve the consolidation to plan with its result."
            notes.add(note)
        }
        return Consolidated(changing, units, notes)
    }

    /**
     * Sort the pallets into what a plan is made of.
     *
     * - `fixed`: loaded pallets, kept exactly where they were confirmed
     * - `now`: pallets the plan may place and (when ready) the loader may load
     * - `later`: expected freight that space is only reserved for (Plan by Packed Status
     *   with Reserve Space for Incoming Freight)
     * - `excluded`: pallets that are not planned, with the reason.
     */
    static func collect(_ project: PyDict, _ mode: String, _ reserve: Bool, _ truckId: Any?) throws -> PyDict {
        _ = try Palletize.refresh(project)
        let byId = try Warehouse.linesById(project)
        let assigned = try Warehouse.assignedLabels(project)
        let fixed = PyList()
        let ready = PyList()
        let packing = PyList()
        let excluded = PyList()
        let con = try consolidated(project)
        for p in try Py.maps(project.get("pallets")) {
            if Py.eq(p.get("state"), "empty") || !Py.truthy(p.get("contents")) {
                continue
            }
            let isChanging = try con.changing.containsKey(Warehouse.keyOf(p.get("label")))
            if isChanging && !Py.truthy(p.get("loaded")) && !Py.truthy(p.get("exception")) {
                if mode == "by_packed" && !reserve {
                    excluded.add(Py.dict("label", p.get("label"), "reason", "It is part of an approved consolidation that is not "
                            + "carried out yet: confirm the transfers, then plan again."))
                }
                continue                // the plan uses what the consolidation leaves behind
            }
            let v = try Warehouse.view(project, p, byId, assigned)
            if Py.truthy(p.get("loaded")) {
                let ld = try Py.map(p.get("loaded"))
                if Py.eq(ld.get("truck_id"), truckId) {
                    let u = try unit(project, p, v, "loaded")
                    u.put("l", ld.get("l"))
                    u.put("w", ld.get("w"))
                    u.put("h", ld.get("h"))
                    fixed.add(u)
                } else {
                    excluded.add(Py.dict("label", p.get("label"), "reason", "It is loaded on another truck."))
                }
                continue
            }
            if Py.truthy(p.get("exception")) {
                let ex = try Py.map(p.get("exception"))
                var reason = "Exception: "
                reason += try jNeed(Warehouse.EXCEPTIONS.get(Py.s(ex.get("reason")))).jToLowerCase()
                if Py.truthy(ex.get("note")) {
                    reason += " (" + (try Values.str(ex.get("note"))) + ")"
                }
                reason += "."
                excluded.add(Py.dict("label", p.get("label"), "reason", reason))
                continue
            }
            if v.get("height_cm") == nil {
                excluded.add(Py.dict("label", p.get("label"), "reason", "Its size is not known: measure it, or correct the "
                        + "dimensions of its boxes."))
                continue
            }
            let limit = try Py.map(project.get("pallet_settings")).get("equipment_max_kg")
            if try Py.truthy(limit) && v.get("gross_kg") != nil && d(v.get("gross_kg")) > d(limit) + 1e-6 {
                excluded.add(Py.dict("label", p.get("label"), "reason", "It is heavier than the handling equipment's limit."))
                continue
            }
            let packed = Py.eq(p.get("packing_status"), "packed")
            (packed ? ready : packing).add(try unit(project, p, v, packed ? "ready" : "in_packing"))
        }
        try fixed.sort { a, b in
            let p = try Py.map(Py.map(a).get("loaded"))
            let q = try Py.map(Py.map(b).get("loaded"))
            return try LoadPlan.byNumber(p.get("seq"), q.get("seq"))
        }
        var future = PyList()
        var notes = JList<String>()
        if mode == "by_truck" || reserve {
            let f = try futurePallets(project)
            future = f.units
            notes = f.notes
        }
        let allNotes = objects(con.notes)
        allNotes.addAll(objects(notes))
        if mode == "by_truck" {
            let now = PyList(ready)
            now.addAll(packing)
            now.addAll(con.units)
            now.addAll(future)
            return Py.dict("fixed", fixed, "now", now, "later", PyList(), "excluded", excluded, "notes", allNotes)
        }
        let later = PyList()
        if reserve {
            later.addAll(packing)
            later.addAll(con.units)
            later.addAll(future)
        }
        return Py.dict("fixed", fixed, "now", ready, "later", later, "excluded", excluded, "notes", allNotes,
                "waiting", reserve ? 0 : packing.size() + con.units.size())
    }

    // ------------------------------------------------------------------------------- stacking
    static func usableHeight(_ truck: PyDict) throws -> Double {
        let inside = try d(truck.get("height_cm")) - d(truck.get("clearance_top_cm"))
        let door = try Py.truthy(truck.get("door_height_cm")) ? d(truck.get("door_height_cm")) : inside
        return door < inside ? door : inside
    }

    static func pairCheck(_ project: PyDict, _ truck: PyDict?, _ lower: PyDict, _ upper: PyDict,
                          _ opts: PackOptions) throws -> PyDict {
        return try pairCheck(project, truck, lower, upper, opts, false)
    }

    /**
     * May `upper` be set on `lower`? `{"ok", "status", "reasons", "spin"}`:
     * `reasons` lists every check that failed or could not be made.
     */
    static func pairCheck(_ project: PyDict, _ truck: PyDict?, _ lower: PyDict, _ upper: PyDict,
                          _ opts: PackOptions, _ forecastAll: Bool) throws -> PyDict {
        let s = try Py.map(project.get("pallet_settings"))
        let no = JList<String>()
        let missing = JList<String>()
        let lowerLabel: String = jStr(lower.get("label"))
        let upperLabel: String = jStr(upper.get("label"))
        if Py.eq(lower.get("kind"), "loaded") && Py.eq(upper.get("kind"), "loaded") {
            no.add("Both are already loaded.")
        }
        if !Py.truthy(upper.get("may_top")) {
            no.add(upperLabel + " is marked: never on top of another pallet.")
        }
        var spin: Bool? = nil
        for turned in [false, true] {
            let ul = try d(turned ? upper.get("w") : upper.get("l"))
            let uw = try d(turned ? upper.get("l") : upper.get("w"))
            if try ul <= d(lower.get("l")) + FIT_TOL && uw <= d(lower.get("w")) + FIT_TOL {
                spin = turned
                break
            }
        }
        if spin == nil {
            no.add(upperLabel + " is larger than the top of " + lowerLabel + ": it would not be fully supported.")
        }
        let room: Double = try Py.truthy(truck) ? usableHeight(truck!) - d(s.get("stack_clearance_cm")) : Double.infinity
        let together = try d(lower.get("h")) + d(upper.get("h"))
        if together > room + 1e-6 {
            no.add("Together they are " + Py.fixed(together, 0) + " cm high; " + Py.fixed(room, 0)
                    + " cm fits under the door and roof with the loading clearance.")
        }
        let lift = s.get("equipment_lift_height_cm")
        if try Py.truthy(lift) && d(lower.get("h")) > d(lift) + 1e-6 {
            no.add("The handling equipment cannot lift a pallet that high.")
        }
        let cap = try Py.map(lower.get("capacity"))
        let carriesNothing = Py.eq(cap.get("status"), "no")
        if carriesNothing {
            no.add(lowerLabel + " carries nothing on top: " + jStr(cap.get("reason")))
        }
        let upperKg = upper.get("gross_kg")
        let lowerKg = lower.get("gross_kg")
        if upperKg == nil {
            missing.add("The gross weight of " + upperLabel + " is not known.")
        }
        if lowerKg == nil {
            missing.add("The gross weight of " + lowerLabel + " is not known.")
        }
        if !carriesNothing {
            if cap.get("kg") == nil {
                missing.add("What " + lowerLabel + " can carry is not known: " + jStr(cap.get("reason")))
            } else if try upperKg != nil && d(upperKg) > d(cap.get("kg")) + 1e-6 {
                let upperWeight = try d(upperKg)
                let carried = try d(cap.get("kg"))
                var text = upperLabel + " weighs " + Py.fixed(upperWeight, 0) + " kg; " + lowerLabel + " carries "
                text += Py.fixed(carried, 0) + " kg."
                no.add(text)
            }
        }
        if try upperKg != nil && lowerKg != nil && d(upperKg) > d(s.get("stack_weight_ratio")) * d(lowerKg) + 1e-6 {
            no.add(upperLabel + " is heavier than " + lowerLabel + " allows (the heavier pallet goes below).")
        }
        if Py.truthy(s.get("stack_same_destination")) && Py.truthy(lower.get("destination"))
                && Py.truthy(upper.get("destination")) {
            let below = try Labels.casefold(Py.s(lower.get("destination")))
            let above = try Labels.casefold(Py.s(upper.get("destination")))
            if below != above {
                no.add("They go to different destinations.")
            }
        }
        for a in try categories(lower) {
            for b in try categories(upper) {
                if try !opts.mayStack(Py.s(a), Py.s(b)) {
                    let what: Any? = Py.truthy(b) ? b : "this freight"
                    let onWhat: Any? = Py.truthy(a) ? a : "this freight"
                    no.add("A stacking rule forbids " + jStr(what) + " on " + jStr(onWhat) + ".")
                }
            }
        }
        if !no.isEmpty() {
            return Py.dict("ok", false, "status", nil, "reasons", unique(no), "spin", spin)
        }
        let real = inTexts(REAL, lower.get("kind")) && inTexts(REAL, upper.get("kind"))
        var status: String
        if !missing.isEmpty() {
            status = "unverified"
        } else if Py.eq(cap.get("status"), "verified") && real {
            status = "verified"
        } else if !real {
            status = "forecast"
        } else {
            status = "unverified"
            missing.add("What " + lowerLabel + " can carry rests on an arrangement nobody confirmed.")
        }
        var ok = status == "verified" || status == "forecast" || Py.truthy(s.get("allow_unverified_stacks"))
        if !ok && forecastAll {
            var weightMissing = false
            for m in missing {
                let low = m.jToLowerCase()
                if low.jContains("weight") && low.jContains("gross") {
                    weightMissing = true
                }
            }
            ok = !weightMissing && cap.get("kg") != nil
        }
        return Py.dict("ok", ok, "status", status, "reasons", objects(missing), "spin", spin)
    }

    // PORT: helper. Java's `texts.contains(value)` of a list of texts, asked with a value of any kind.
    private static func inTexts(_ texts: JList<String>, _ v: Any?) -> Bool {
        guard let s = jValue(v) as? String else {
            return false
        }
        return texts.contains(s)
    }

    private static func categories(_ unit: PyDict) throws -> PyList {
        return try Py.truthy(unit.get("categories")) ? Py.list(unit.get("categories")) : Py.listOf("")
    }

    private static func weight(_ u: PyDict) throws -> Double {
        return try u.get("gross_kg") != nil ? d(u.get("gross_kg")) : -1.0
    }

    static func match(_ project: PyDict, _ truck: PyDict?, _ units: PyList, _ opts: PackOptions) throws -> Matched {
        return try match(project, truck, units, opts, false)
    }

    /**
     * Pairs (lower, upper) among `units`, as many as a greedy search finds, and the list of
     * pallets that could not be verified for stacking. Heavier pallets become the lower ones.
     */
    static func match(_ project: PyDict, _ truck: PyDict?, _ units: PyList, _ opts: PackOptions,
                      _ forecastAll: Bool) throws -> Matched {
        var best = PyList()
        let blocked = PyDict()
        let all: JList<PyDict> = try Py.maps(units)
        let heaviestFirst = JList<PyDict>(all)
        try heaviestFirst.sort { a, b in
            let wa = try LoadPlan.weight(a)
            let wb = try LoadPlan.weight(b)
            var c = jCompare(-wa, -wb)
            if c != 0 {
                return c
            }
            let fa = try LoadPlan.d(a.get("l")) * LoadPlan.d(a.get("w"))
            let fb = try LoadPlan.d(b.get("l")) * LoadPlan.d(b.get("w"))
            c = jCompare(-fa, -fb)
            if c != 0 {
                return c
            }
            return try Json.compareCodePoints(Py.s(a.get("label")), Py.s(b.get("label")))
        }
        for order in ["heavy_upper", "tall_upper"] {
            let used = JSet<AnyHashable>()
            let pairs = PyList()
            for lower in heaviestFirst {
                if used.contains(hashed(lower.get("label"))) {
                    continue
                }
                var chosen: PyDict? = nil
                var chosenCheck: PyDict? = nil
                for upper in all {
                    if upper === lower || used.contains(hashed(upper.get("label"))) {
                        continue
                    }
                    let c = try pairCheck(project, truck, lower, upper, opts, forecastAll)
                    if Py.b(c.get("ok")) {
                        if try chosen == nil || prefer(upper, chosen!, order) {
                            chosen = upper
                            chosenCheck = c
                        }
                    } else if isText(c.get("status"), "unverified") {
                        let lowerLabel = try Py.s(lower.get("label"))
                        if !blocked.containsKey(lowerLabel) {
                            blocked.put(lowerLabel, try Py.list(c.get("reasons")).get(0))
                        }
                    }
                }
                if chosen == nil {
                    continue
                }
                used.add(hashed(lower.get("label")))
                used.add(hashed(chosen!.get("label")))
                pairs.add(Py.dict("lower", lower, "upper", chosen!, "status", chosenCheck!.get("status"),
                        "reasons", chosenCheck!.get("reasons"), "spin", chosenCheck!.get("spin")))
            }
            if pairs.size() > best.size() {
                best = pairs
            }
        }
        let inPair = JSet<AnyHashable>()
        for p in try Py.maps(best) {
            inPair.add(hashed(try Py.map(p.get("lower")).get("label")))
            inPair.add(hashed(try Py.map(p.get("upper")).get("label")))
        }
        let labels = JList<String>(blocked.keySet())
        labels.sort { a, b in Json.compareCodePoints(a, b) }
        let unverified = PyList()
        for k in labels {
            if !inPair.contains(hashed(k)) {
                unverified.add(Py.dict("label", k, "reason", blocked.get(k)))
            }
        }
        try best.sort { a, b in
            let p = try Py.map(a)
            let q = try Py.map(b)
            let c = try jCompare(LoadPlan.rank(p), LoadPlan.rank(q))
            if c != 0 {
                return c
            }
            return try jCompare(LoadPlan.height(p), LoadPlan.height(q))
        }
        return Matched(best, unverified)
    }

    /** Is `a` strictly the better upper pallet than `b` in this order of preference? */
    private static func prefer(_ a: PyDict, _ b: PyDict, _ order: String) throws -> Bool {
        let heavy = order == "heavy_upper"
        let ka: JList<Double> = try heavy ? JList<Double>.of(weight(a), d(a.get("h"))) : JList<Double>.of(d(a.get("h")), weight(a))
        let kb: JList<Double> = try heavy ? JList<Double>.of(weight(b), d(b.get("h"))) : JList<Double>.of(d(b.get("h")), weight(b))
        if ka[0] != kb[0] {
            return ka[0] > kb[0]
        }
        return ka[1] > kb[1]
    }

    private static func rank(_ pair: PyDict) throws -> Int {
        let status = pair.get("status")
        if isText(status, "verified") {
            return 0
        }
        if isText(status, "forecast") {
            return 1
        }
        if isText(status, "unverified") {
            return 2
        }
        throw Values.Refused("no rank for " + (try Values.repr(status)))
    }

    private static func height(_ pair: PyDict) throws -> Double {
        return try d(Py.map(pair.get("lower")).get("h")) + d(Py.map(pair.get("upper")).get("h"))
    }

    // ------------------------------------------------------------------- pallets as engine freight
    static func planSettings(_ project: PyDict) throws -> PyDict {
        return try planSettings(project, nil)
    }

    static func planSettings(_ project: PyDict, _ seconds: Double?) throws -> PyDict {
        let base = try Py.map(project.get("settings"))
        let mode = base.get("mode")
        var perMode: Double
        if isText(mode, "quick") {
            perMode = 1.0
        } else if isText(mode, "balanced") {
            perMode = 2.5
        } else if isText(mode, "max_cube") {
            perMode = 6.0
        } else {
            throw Values.Refused("no search mode " + (try Values.repr(mode)))
        }
        var limit: Double
        if seconds != nil {
            limit = seconds!
        } else {
            let wanted = try Py.truthy(base.get("time_limit_s")) ? d(base.get("time_limit_s")) : perMode
            limit = 20.0 < wanted ? 20.0 : wanted
        }
        let raw = PyDict(base)
        raw.put("mode", "balanced")
        raw.put("time_limit_s", limit > 0.3 ? limit : 0.3)
        raw.put("planning", "single")
        raw.put("keep_orders_together", false)
        raw.put("reach_limit_cm", nil)
        raw.put("stack_rules", PyList())
        raw.put("weight_guard_ratio", try Py.map(project.get("pallet_settings")).get("stack_weight_ratio"))
        return try Planner.normalizeSettings(raw)
    }

    /** The freight line the engine sees for a column of two pallets. */
    private static func columnLine(_ composite: PyDict) throws -> PyDict {
        let lo = try Py.map(composite.get("lower"))
        let up = try Py.map(composite.get("upper"))
        let spin = Py.truthy(composite.get("spin"))
        let ul = try d(spin ? up.get("w") : up.get("l"))
        let uw = try d(spin ? up.get("l") : up.get("w"))
        var weight: Any? = nil
        if lo.get("gross_kg") != nil && up.get("gross_kg") != nil {
            weight = try d(lo.get("gross_kg")) + d(up.get("gross_kg"))
        }
        let stop = PyList()
        stop.add(lo.get("stop"))
        stop.add(up.get("stop"))
        let ll = try d(lo.get("l"))
        let lw = try d(lo.get("w"))
        let loLabel: String = jStr(lo.get("label"))
        let upLabel: String = jStr(up.get("label"))
        let line = PyDict()
        line.put("id", "col:" + loLabel + "+" + upLabel)
        line.put("sku", loLabel + "+" + upLabel)
        line.put("name", upLabel + " on " + loLabel)
        line.put("length_cm", ul > ll ? ul : ll)
        line.put("width_cm", uw > lw ? uw : lw)
        line.put("height_cm", try d(lo.get("h")) + d(up.get("h")))
        line.put("weight_kg", weight)
        line.put("quantity", 1)
        line.put("freight_type", "pallet")
        line.put("rotation", "upright")
        line.put("stackable", false)
        line.put("floor_only", true)
        line.put("destination", lo.get("destination"))
        line.put("delivery_stop", try smallest(stop))
        return try Planner.normalizeLine(line)
    }

    private static func line(_ u: PyDict) throws -> PyDict {
        return try line(u, nil, false)
    }

    /**
     * The freight line the engine sees for a pallet. `carries`: what the pallet can carry,
     * when it is the lower one of a stack; `upper`: it stands on another pallet.
     */
    private static func line(_ u: PyDict, _ carries: PyDict?, _ upper: Bool) throws -> PyDict {
        var name = "Pallet " + jStr(u.get("label"))
        if Py.truthy(u.get("loose")) {
            let c = try Py.map(Py.list(u.get("contents")).getChecked(0))
            let what: Any? = Py.truthy(c.get("sku")) ? c.get("sku") : c.get("name")
            name = "Loose freight " + jStr(u.get("label")) + ": " + jStr(what)
        }
        let made = PyDict()
        made.put("id", "plt:" + jStr(u.get("label")))
        made.put("sku", u.get("label"))
        made.put("name", name)
        made.put("length_cm", u.get("l"))
        made.put("width_cm", u.get("w"))
        made.put("height_cm", u.get("h"))
        made.put("weight_kg", u.get("gross_kg"))
        made.put("quantity", 1)
        made.put("freight_type", "pallet")
        made.put("rotation", "upright")
        made.put("stackable", false)
        made.put("floor_only", !upper)
        made.put("destination", u.get("destination"))
        made.put("delivery_stop", u.get("stop"))
        made.put("category", "")
        if Py.truthy(u.get("loose")) && Py.truthy(u.get("rules")) {     // a loose piece keeps the stacking rules of its manifest line
            made.putAll(try Py.map(u.get("rules")))
            made.put("freight_type", "carton")
        }
        if carries != nil {         // the lower pallet of a stack
            made.put("stackable", true)
            made.put("max_stack", 2)
            made.put("max_load_kg", carries!.get("kg"))
        }
        return try Planner.normalizeLine(made)
    }

    private static func asLoaded(_ u: PyDict, _ ld: PyDict) throws -> PyDict {
        let out = PyDict(u)
        out.put("l", try need(ld, "l"))
        out.put("w", try need(ld, "w"))
        out.put("h", try need(ld, "h"))
        return out
    }

    private static func asReady(_ u: PyDict) -> PyDict {
        let out = PyDict(u)
        out.put("kind", "ready")
        return out
    }

    private final class FixedRows {
        let lines: PyList
        let rows: PyList

        init(_ lines: PyList, _ rows: PyList) {
            self.lines = lines
            self.rows = rows
        }
    }

    /**
     * Loaded pallets as lines and placements, in the order they were loaded. A stack that is
     * recorded on the trailer is a fact; whether it passes the stacking checks is said with it.
     */
    private static func fixedRows(_ project: PyDict, _ truck: PyDict, _ fixed: PyList,
                                  _ opts: PackOptions) throws -> FixedRows {
        let lines = PyList()
        let rows = PyList()
        let byKey = JMap<String, PyDict>()
        let above = JMap<String, PyDict>()
        for u in try Py.maps(fixed) {
            byKey.put(try Warehouse.keyOf(u.get("label")), u)
        }
        for u in try Py.maps(fixed) {
            let on = try need(Py.map(u.get("loaded")), "on")
            if Py.truthy(on) {
                above.put(try Warehouse.keyOf(on), u)
            }
        }
        var i = 0
        for u in try Py.maps(fixed) {
            let ld = try Py.map(u.get("loaded"))
            let onAnother = Py.truthy(ld.get("on"))
            let upper: PyDict? = try above.get(Warehouse.keyOf(u.get("label")))
            var lower: PyDict? = nil
            if onAnother {
                lower = try byKey.get(Warehouse.keyOf(ld.get("on")))
            }
            let carries: PyDict? = try Py.truthy(upper) ? Py.map(u.get("capacity")) : nil
            let made = try LoadPlan.line(asLoaded(u, ld), carries, onAnother)
            let info = Py.dict("tier", onAnother ? "upper" : "floor")
            let pairLower: PyDict? = Py.truthy(upper) ? u : (Py.truthy(lower) ? lower : nil)
            let pairUpper: PyDict? = Py.truthy(upper) ? upper : (Py.truthy(lower) ? u : nil)
            if pairLower != nil {
                let c = try pairCheck(project, truck, asReady(pairLower!), asReady(pairUpper!), opts)
                let stack: Any? = Py.b(c.get("ok")) && Py.truthy(c.get("status")) ? c.get("status") : "unverified"
                info.put("stack", stack)
                info.put("stack_reasons", c.get("reasons"))
                if Py.truthy(upper) {
                    info.put("under", upper!.get("label"))
                } else {
                    info.put("on", lower!.get("label"))
                }
            }
            lines.add(made)
            let row = PyDict()
            row.put("line", i)
            row.put("unit", 1)
            row.put("locked", true)
            row.put("x", try need(ld, "x"))
            row.put("y", try need(ld, "y"))
            row.put("z", try need(ld, "z"))
            row.put("l", try need(ld, "l"))
            row.put("w", try need(ld, "w"))
            row.put("h", try need(ld, "h"))
            row.put("_info", info)
            rows.add(row)
            i += 1
        }
        return FixedRows(lines, rows)
    }

    /** One member of a layout: a pallet that stays, a single pallet, or a pair as one column. */
    private final class Member {
        let kind: String
        let what: PyDict

        init(_ kind: String, _ what: PyDict) {
            self.kind = kind
            self.what = what
        }
    }

    /** The rows of a layout while it is taken apart into one row per pallet. */
    private final class Rows {
        let lines = PyList()
        let rows = PyList()
        let units = PyList()
        let info = JMap<String, PyDict>()

        init() {
        }

        func put(_ u: PyDict, _ line: PyDict, _ row: PyDict, _ more: PyDict) throws {
            lines.add(line)
            units.add(u)
            let full = Py.dict("line", lines.size() - 1, "unit", 1)
            full.putAll(row)
            rows.add(full)
            let i = Py.dict("index", lines.size() - 1)
            i.putAll(more)
            info.put(try Py.s(u.get("label")), i)
        }
    }

    private static func boxOf(_ row: PyDict, _ locked: Bool) throws -> PyDict {
        let out = try pick(row, "x", "y", "z", "l", "w", "h")
        out.put("locked", locked)
        return out
    }

    private static func tierOf(_ row: PyDict) throws -> String {
        return try d(row.get("z")) > 0.01 ? "upper" : "floor"
    }

    /**
     * One attempt: place `units` (with the given pairs as columns) around `kept`.
     *
     * `kept` stay exactly where they are. Returns the checked plan and, per unit, where it
     * went.
     */
    static func layout(_ project: PyDict, _ truck: PyDict, _ kept: JList<Kept>, _ units: PyList, _ pairs: PyList,
                       _ seconds: Double, _ progress: Planner.Progress?, _ label: String) throws -> Layout {
        let settings = try planSettings(project, seconds)
        let paired = JSet<AnyHashable>()
        for p in try Py.maps(pairs) {
            paired.add(hashed(try Py.map(p.get("lower")).get("label")))
            paired.add(hashed(try Py.map(p.get("upper")).get("label")))
        }
        let lines = PyList()
        let keepRows = PyList()
        let members = JList<Member>()
        for k in kept {
            let row = PyDict(k.row)
            row.put("line", lines.size())
            lines.add(k.line)
            keepRows.add(row)
            members.add(Member("kept", k.unit))
        }
        for u in try Py.maps(units) {
            if !paired.contains(hashed(u.get("label"))) {
                lines.add(try LoadPlan.line(u))
                members.add(Member("single", u))
            }
        }
        for p in try Py.maps(pairs) {
            lines.add(try columnLine(p))
            members.add(Member("pair", p))
        }
        let fresh = lines.size() - kept.size()
        var placed: PyList
        let reasons = JMap<Int, Any?>()
        if fresh != 0 {
            var relay: Planner.Progress? = nil
            if let report = progress {
                relay = { ev in
                    try report(Py.dict("stage", label + jStr(ev.get("stage")), "fraction", ev.get("fraction")))
                }
            }
            let draft = try planner(truck, lines, settings, relay, keepRows.isEmpty() ? nil : keepRows)
            placed = try byStep(Py.list(draft.get("placements")))
            for u in try Py.maps(draft.get("unplaced")) {
                reasons.put(try Py.i(u.get("line")), u.get("reason"))
            }
        } else {
            placed = PyList()
            var n = 0
            for r in try Py.maps(keepRows) {
                n += 1
                let row = PyDict(r)
                row.put("step", n)
                placed.add(row)
            }
        }

        // ---- back to one row per pallet
        let out = Rows()
        let left = PyList()
        for r in try Py.maps(placed) {
            let at = try index(r.get("line"))
            let member = try members.getChecked(at)
            let m = member.what
            if member.kind == "kept" {
                let k = try kept.getChecked(at)
                let row = k.row
                let more: PyDict = try Py.truthy(row.get("_info")) ? Py.map(row.get("_info")) : Py.dict("tier", tierOf(row))
                try out.put(m, k.line, boxOf(row, true), more)
            } else if member.kind == "single" {
                let box = try boxOf(r, false)
                try out.put(m, Py.map(lines.getChecked(at)), box, Py.dict("tier", tierOf(r)))
            } else {
                let lo = try Py.map(m.get("lower"))
                let up = try Py.map(m.get("upper"))
                let cl = try d(Py.map(lines.getChecked(at)).get("length_cm"))
                let spun = try abs(d(r.get("l")) - cl) > 1e-6
                let spin = Py.truthy(m.get("spin"))
                let loL = try d(lo.get("l"))
                let loW = try d(lo.get("w"))
                let upL = try d(spin ? up.get("w") : up.get("l"))
                let upW = try d(spin ? up.get("l") : up.get("w"))
                let ll = spun ? loW : loL
                let lw = spun ? loL : loW
                let ul = spun ? upW : upL
                let uw = spun ? upL : upW
                let lx = try d(r.get("x")) + (d(r.get("l")) - ll) / 2
                let ly = try d(r.get("y")) + (d(r.get("w")) - lw) / 2
                let lowerLine = try LoadPlan.line(lo, Py.map(lo.get("capacity")), false)
                let lowerRow = Py.dict("x", lx, "y", ly, "z", r.get("z"), "l", ll, "w", lw, "h", lo.get("h"), "locked", false)
                let lowerInfo = Py.dict("tier", "floor", "under", up.get("label"), "stack", m.get("status"),
                        "stack_reasons", m.get("reasons"))
                try out.put(lo, lowerLine, lowerRow, lowerInfo)
                let upperLine = try LoadPlan.line(up, nil, true)
                let ux: Double = lx + (ll - ul) / 2
                let uy: Double = ly + (lw - uw) / 2
                let uz: Double = try d(r.get("z")) + d(lo.get("h"))
                let upperRow = Py.dict("x", ux, "y", uy, "z", uz, "l", ul,
                        "w", uw, "h", up.get("h"), "locked", false)
                let upperInfo = Py.dict("tier", "upper", "on", lo.get("label"), "stack", m.get("status"),
                        "stack_reasons", m.get("reasons"))
                try out.put(up, upperLine, upperRow, upperInfo)
            }
        }

        // loose pieces set on other loose pieces: name what each one mainly stands on
        for k in 0..<out.units.size() {
            let u = try Py.map(out.units.get(k))
            let row = try Py.map(out.rows.get(k))
            let own: PyDict = try jNeed(lookup(out.info, u.get("label")))
            if try !Py.truthy(u.get("loose")) || d(row.get("z")) <= 0.01 || Py.truthy(own.get("on")) {
                continue
            }
            var best: PyDict? = nil
            var area = 0.0
            for j in 0..<out.units.size() {
                let below = try Py.map(out.rows.get(j))
                if try abs(d(below.get("z")) + d(below.get("h")) - d(row.get("z"))) > 0.5 {
                    continue
                }
                let alongX = try overlap(d(row.get("x")), d(row.get("l")), d(below.get("x")), d(below.get("l")))
                let alongY = try overlap(d(row.get("y")), d(row.get("w")), d(below.get("y")), d(below.get("w")))
                let a = alongX * alongY
                if a > area {
                    best = try Py.map(out.units.get(j))
                    area = a
                }
            }
            if best != nil {
                let cap = try Py.map(best!.get("capacity"))
                let status = Py.eq(cap.get("status"), "verified") ? "verified" : "unverified"
                var why = PyList()
                if status != "verified" {
                    why = Py.listOf(Py.truthy(cap.get("reason")) ? cap.get("reason") : "Load-bearing capacity not known.")
                }
                own.put("on", best!.get("label"))
                own.put("stack", status)
                own.put("stack_reasons", why)
                let other: PyDict = try jNeed(lookup(out.info, best!.get("label")))
                if !other.containsKey("under") {
                    other.put("under", u.get("label"))
                }
                if !other.containsKey("stack") {
                    other.put("stack", status)
                }
            }
        }
        for i in 0..<members.size() {
            if !reasons.containsKey(i) {
                continue
            }
            let member = members.get(i)
            let both: JList<PyDict> = try member.kind == "pair"
                    ? JList<PyDict>.of(Py.map(member.what.get("lower")), Py.map(member.what.get("upper")))
                    : JList<PyDict>.of(member.what)
            let reason: Any? = reasons.get(i) ?? nil
            for u in both {
                out.lines.add(try LoadPlan.line(u))
                out.units.add(u)
                let at = out.lines.size() - 1
                left.add(Py.dict("line", at, "count", 1, "reason", reason))
                out.info.put(try Py.s(u.get("label")), Py.dict("index", at, "unplaced", reason))
            }
        }
        let result = Layout()
        result.plan = try Planner.buildPlan(truck, out.lines, settings, out.rows, left, "pallets", 0.0, 0, 0, nil, 1, false,
                nil, "", "lp-" + ids(), "pallet")
        result.units = out.units
        result.info = out.info
        result.pairs = pairs
        return result
    }

    private static func overlap(_ a: Double, _ sizeA: Double, _ b: Double, _ sizeB: Double) -> Double {
        let end = a + sizeA < b + sizeB ? a + sizeA : b + sizeB
        let start = a > b ? a : b
        let v = end - start
        return v > 0.0 ? v : 0.0
    }

    /** The placed pallets of a layout, as fixed rows for the next one. */
    private static func keep(_ result: Layout) throws -> JList<Kept> {
        let plan = result.plan
        let out = JList<Kept>()
        let lines = try Py.list(plan.get("lines"))
        for r in try Py.maps(byStep(Py.list(plan.get("placements")))) {
            let u = try Py.map(result.units.getChecked(index(r.get("line"))))
            let i: PyDict = try jNeed(lookup(result.info, u.get("label")))
            let row = try pick(r, "x", "y", "z", "l", "w", "h")
            row.put("locked", true)
            row.put("unit", 1)
            let info = PyDict(i)
            info.remove("index")
            row.put("_info", info)
            out.add(Kept(u, try Py.map(lines.getChecked(index(r.get("line")))), row))
        }
        return out
    }

    private final class Placed {
        let count: Int
        let volume: Any

        init(_ count: Int, _ volume: Any) {
            self.count = count
            self.volume = volume
        }
    }

    private static func placed(_ result: Layout, _ units: PyList) throws -> Placed {
        let labels = JSet<AnyHashable>()
        for u in try Py.maps(units) {
            labels.add(hashed(u.get("label")))
        }
        var n = 0
        let volumes = PyList()
        for r in try Py.maps(result.plan.get("placements")) {
            let u = try Py.map(result.units.getChecked(index(r.get("line"))))
            if labels.contains(hashed(u.get("label"))) {
                n += 1
                volumes.add(u.get("product_volume_m3"))
            }
        }
        return Placed(n, try Values.sum(volumes))
    }

    /**
     * Try the stack choices the stacking mode allows and keep the best valid layout.
     *
     * `then` gives a number to maximise second (the freight a later phase still fits).
     */
    static func bestLayout(_ project: PyDict, _ truck: PyDict, _ kept: JList<Kept>, _ units: PyList, _ seconds: Double,
                           _ progress: Planner.Progress?, _ label: String, _ forecastAll: Bool,
                           _ then: Then?) throws -> Best {
        let s = try Py.map(project.get("pallet_settings"))
        let opts = try Planner.packOptions(Py.map(project.get("settings")))
        let mode = s.get("stack_mode")
        let notes = JList<String>()
        // pallets that already stand on one another, banded: a stack whatever the stacking mode says
        let built = PyList()
        let inStack = JSet<AnyHashable>()
        let byKey = JMap<String, PyDict>()
        let all: JList<PyDict> = try Py.maps(units)
        for u in all {
            byKey.put(try Warehouse.keyOf(u.get("label")), u)
        }
        for u in all {
            let below: Any? = Py.truthy(u.get("stacked_on")) ? u.get("stacked_on") : ""
            let found: PyDict? = try byKey.get(Warehouse.keyOf(below))
            guard let lower = found else {
                continue
            }
            if lower === u || inStack.contains(hashed(lower.get("label"))) || inStack.contains(hashed(u.get("label"))) {
                continue
            }
            let c = try pairCheck(project, truck, lower, u, opts, forecastAll)
            if c.get("spin") == nil {
                var note = jStr(u.get("label")) + " is recorded on top of " + jStr(lower.get("label"))
                note += " but is larger than it: planned as two " + "pallets. Check the record."
                notes.add(note)
                continue
            }
            var status: Any? = "unverified"
            if isText(c.get("status"), "verified") || isText(c.get("status"), "forecast") {
                status = c.get("status")
            }
            built.add(Py.dict("lower", lower, "upper", u, "status", status, "reasons", c.get("reasons"), "spin", c.get("spin")))
            inStack.add(hashed(lower.get("label")))
            inStack.add(hashed(u.get("label")))
        }
        if !built.isEmpty() {
            notes.add(String(built.size()) + " stack" + plural(built.size()) + " of two pallets already built and banded: "
                    + "each is planned as one column.")
        }
        let single = PyList()
        for u in all {
            if !inStack.contains(hashed(u.get("label"))) {
                single.add(u)
            }
        }
        let matched: Matched = try Py.eq(mode, "single") ? Matched(PyList(), PyList())
                : match(project, truck, single, opts, forecastAll)
        let pairs = matched.pairs
        let unverified = PyList(matched.unverified)
        for p in try Py.maps(built) {
            if isText(p.get("status"), "unverified") {
                let why = try Py.list(p.get("reasons"))
                let reason: Any? = Py.truthy(why) ? why.get(0) : "It did not pass the stacking checks."
                unverified.add(Py.dict("label", try Py.map(p.get("upper")).get("label"), "reason", reason))
            }
        }
        let tried = JMap<Int, Layout>()
        let run: (Int) throws -> Layout = { k in
            var r: Layout? = tried.get(k)
            if r == nil {
                let chosen = PyList(built)
                chosen.addAll(pairs.subList(0, Swift.min(k, pairs.size())))
                let made = try LoadPlan.layout(project, truck, kept, units, chosen, seconds, progress, label)
                let done = try LoadPlan.placed(made, units)
                made.placed = done.count
                made.volume = done.volume
                var fits = 0
                if then != nil && Py.truthy(made.plan.get("valid")) {
                    fits = try then!.fit(made)
                }
                made.then = fits
                tried.put(k, made)
                r = made
            }
            return r!
        }

        let base = try run(0)
        let count = pairs.size()
        let doubled = Py.eq(mode, "double")
        var more = false
        if count != 0 {
            more = doubled || base.placed < units.size()
            if !more && then != nil {
                more = try base.then < then!.total()
            }
        }
        if more {
            let shortOf = units.size() - base.placed
            let choices = JSet<Int>()
            if doubled {
                choices.add(count)
            } else {
                choices.add(Swift.min(count, Swift.max(1, shortOf)))
                choices.add(count)
            }
            for k in choices.items() {
                _ = try run(k)
            }
            var allShort = true
            for r in tried.values() {
                if !(r.placed < units.size()) {
                    allShort = false
                }
            }
            if Py.eq(mode, "auto") && count > 2 && allShort {
                _ = try run(Swift.max(1, count / 2))
            }
        }
        let valid = JMap<Int, Layout>()
        for e in tried.entrySet() {
            if Py.truthy(e.value.plan.get("valid")) {
                valid.put(e.key, e.value)
            }
        }
        if valid.isEmpty() {
            valid.put(0, base)
        }
        let sign = doubled ? 1 : -1         // Double Stack Allowed prefers stacks, Automatic avoids them
        var kBest: Int? = nil
        for k in valid.keySet() {
            if try kBest == nil || better(valid.get(k)!, sign * k, valid.get(kBest!)!, sign * kBest!) {
                kBest = k
            }
        }
        let best: Layout = valid.get(kBest!)!
        if tried.size() > 1 {
            let ks = JList<Int>(tried.keySet())
            ks.sort()
            let names = JList<String>()
            for k in ks {
                names.add(String(k) + " stacks")
            }
            var note = String(tried.size()) + " stack arrangements were tried (" + jJoin(", ", names) + "); "
            note += "the one with " + String(kBest!) + " is kept."
            notes.add(note)
        }
        return Best(best, unverified, notes)
    }

    private static func better(_ a: Layout, _ ka: Int, _ b: Layout, _ kb: Int) throws -> Bool {
        if a.placed != b.placed {
            return a.placed > b.placed
        }
        if a.then != b.then {
            return a.then > b.then
        }
        let va = try Values.round(a.volume, 4)
        let vb = try Values.round(b.volume, 4)
        if try !Values.eq(va, vb) {
            return try Values.gt(va, vb)
        }
        return ka > kb
    }

    // ----------------------------------------------------------------------------- making a plan
    static func activeTruck(_ project: PyDict) throws -> PyDict {
        let trucks = try Py.list(project.get("trucks"))
        var truck: PyDict? = nil
        for t in try Py.maps(trucks) {
            if Py.eq(t.get("id"), project.get("active_truck_id")) {
                truck = t
                break
            }
        }
        if !Py.truthy(truck) {
            truck = try Py.truthy(trucks) ? Py.map(trucks.get(0)) : nil
        }
        if truck == nil {
            throw Warehouse.WarehouseError("Add and select a truck first.")
        }
        let problems = try Planner.truckProblems(truck!)
        if !problems.isEmpty() {
            let name: String = try Py.truthy(truck!.get("name")) ? Values.str(truck!.get("name")) : "The truck"
            let message: String = jStr(try Py.map(problems.get(0)).get("message"))
            throw Warehouse.WarehouseError(name + ": " + message)
        }
        return truck!
    }

    private final class Committed {
        let unit: PyDict
        let lower: PyDict
        let check: PyDict

        init(_ unit: PyDict, _ lower: PyDict, _ check: PyDict) {
            self.unit = unit
            self.lower = lower
            self.check = check
        }
    }

    /**
     * Stacks of the approved plan whose lower pallet is loaded and whose upper pallet is not: the
     * upper pallet keeps its place on top, as long as the pair still passes the checks.
     */
    private static func committed(_ project: PyDict, _ truck: PyDict, _ fixed: PyList, _ free: PyList,
                                  _ opts: PackOptions) throws -> JList<Committed> {
        let approved = try Py.map(project.get("load")).get("plan")
        var old = PyList()
        if try Py.truthy(approved) && Py.truthy(Py.map(approved).get("units")) {
            old = try Py.list(Py.map(approved).get("units"))
        }
        let want = JMap<String, String>()
        for u in try Py.maps(old) {
            if Py.truthy(u.get("on")) && Py.truthy(u.get("placed")) {
                let from = try Warehouse.keyOf(need(u, "label"))
                want.put(from, try Warehouse.keyOf(u.get("on")))
            }
        }
        let loaded = JMap<String, PyDict>()
        let hasTop = JSet<String>()
        for u in try Py.maps(fixed) {
            loaded.put(try Warehouse.keyOf(u.get("label")), u)
        }
        for u in try Py.maps(fixed) {
            let on = try Py.map(u.get("loaded")).get("on")
            if Py.truthy(on) {
                hasTop.add(try Warehouse.keyOf(on))
            }
        }
        let out = JList<Committed>()
        for u in try Py.maps(free) {
            let wanted: String? = try want.get(Warehouse.keyOf(u.get("label")))
            let found: PyDict? = loaded.get(wanted == nil ? "" : wanted!)
            guard let lower = found else {
                continue
            }
            if try hasTop.contains(Warehouse.keyOf(lower.get("label")))
                    || d(Py.map(lower.get("loaded")).get("z")) > 0.01 {
                continue
            }
            let c = try pairCheck(project, truck, lower, u, opts)
            if Py.b(c.get("ok")) {
                hasTop.add(try Warehouse.keyOf(lower.get("label")))
                out.add(Committed(u, lower, c))
            }
        }
        return out
    }

    /** What a plan was made from, to tell later whether it still describes the warehouse. */
    static func fingerprint(_ project: PyDict, _ truck: PyDict, _ sets: PyDict) throws -> Fingerprint {
        let snap = PyDict()
        for group in ["fixed", "now", "later"] {
            for u in try Py.maps(sets.get(group)) {
                let cap = try Py.map(u.get("capacity"))
                var pos: Any? = nil
                if Py.truthy(u.get("loaded")) {
                    let ld = try Py.map(u.get("loaded"))
                    let x = try Values.round(need(ld, "x"), 2)
                    let y = try Values.round(need(ld, "y"), 2)
                    let z = try Values.round(need(ld, "z"), 2)
                    pos = Py.listOf(x, y, z)
                }
                let label = try Py.s(u.get("label"))
                let one = PyDict()
                one.put("kind", u.get("kind"))
                one.put("group", group)
                one.put("l", try Values.round(u.get("l"), 2))
                one.put("w", try Values.round(u.get("w"), 2))
                one.put("h", try Values.round(u.get("h"), 2))
                one.put("gross_kg", u.get("gross_kg"))
                one.put("cap", cap.get("kg"))
                one.put("cap_status", cap.get("status"))
                one.put("may_top", u.get("may_top"))
                one.put("destination", u.get("destination"))
                one.put("pos", pos)
                snap.put(label, one)
            }
        }
        let truckFields = PyDict()
        for k in Planner.HASH_TRUCK_FIELDS {
            truckFields.put(k, try need(truck, k))
        }
        let ps = try Py.map(project.get("pallet_settings"))
        let keys = JList<String>(ps.keySet())
        keys.sort { a, b in Json.compareCodePoints(a, b) }
        let settings = PyList()
        for k in keys {
            settings.add(ps.get(k))
        }
        let load = try Py.map(project.get("load"))
        let payload = try Py.dict("units", snap, "truck", truckFields, "settings", settings,
                "mode", Py.listOf(need(load, "mode"), need(load, "reserve")))
        return Fingerprint(try Planner.sha1(Json.dumps(payload, Json.style().sortKeys())), snap)
    }

    static func makePlan(_ project: PyDict) throws -> PyDict {
        return try makePlan(project, nil)
    }

    // PORT: Java's anonymous `Then` of `makePlan`: the number of later pallets that still fit
    // around a layout. A class written inside a function of Swift cannot use the function's
    // variables, so it stands here and is handed them.
    private final class LaterFit: Then {
        let project: PyDict
        let truck: PyDict
        let later: PyList
        let seconds: Double

        init(_ project: PyDict, _ truck: PyDict, _ later: PyList, _ seconds: Double) {
            self.project = project
            self.truck = truck
            self.later = later
            self.seconds = seconds
        }

        func fit(_ result: Layout) throws -> Int {
            if later.isEmpty() {
                return 0
            }
            let b = try LoadPlan.bestLayout(project, truck, LoadPlan.keep(result), later, seconds < 1.5 ? seconds : 1.5, nil, "",
                    false, nil)
            result.later = b.best
            return try LoadPlan.placed(b.best, later).count
        }

        func total() throws -> Int {
            return later.size()
        }
    }

    /**
     * Plan the trailer from the project's pallets, in the project's planning mode. Returns the
     * record that becomes `load.pending`: nothing is applied until the user approves it.
     */
    static func makePlan(_ project: PyDict, _ progress: Planner.Progress?) throws -> PyDict {
        let t0 = try perf()
        let truck = try activeTruck(project)
        let load = try Py.map(project.get("load"))
        let mode = try Py.s(load.get("mode"))
        let reserve = Py.truthy(load.get("reserve")) && mode == "by_packed"
        let sets = try collect(project, mode, reserve, truck.get("id"))
        let fixed = try Py.list(sets.get("fixed"))
        let now = try Py.list(sets.get("now"))
        let later = try Py.list(sets.get("later"))
        let excluded = try Py.list(sets.get("excluded"))
        if fixed.isEmpty() && now.isEmpty() && later.isEmpty() {
            var consolidation = false
            for x in try Py.maps(excluded) {
                if try Py.s(x.get("reason")).jContains("approved consolidation") {
                    consolidation = true
                }
            }
            if mode == "by_packed" && consolidation {
                throw Warehouse.WarehouseError("Every packed pallet is part of an approved consolidation that is not carried out "
                        + "yet. Confirm the transfers in the Consolidation section, or use Plan by Truck to "
                        + "see the load as it will be after them.")
            }
            if mode == "by_packed" && Py.truthy(sets.get("waiting")) {
                throw Warehouse.WarehouseError("No pallet is packed and ready to load yet. Plan by Packed Status only uses "
                        + "completed pallets: mark pallets as Packed when they are finished, or use Plan by Truck.")
            }
            throw Warehouse.WarehouseError("There is nothing to plan: no pallet holds boxes yet. Import pallet assignments or "
                    + "put boxes on pallets first.")
        }
        let opts = try Planner.packOptions(Py.map(project.get("settings")))
        let seconds = try d(planSettings(project).get("time_limit_s"))
        let fixedRows = try LoadPlan.fixedRows(project, truck, fixed, opts)
        let kept = JList<Kept>()
        for k in 0..<fixed.size() {
            let unitOf = try Py.map(fixed.get(k))
            let lineOfUnit = try Py.map(fixedRows.lines.get(k))
            let rowOfUnit = try Py.map(fixedRows.rows.get(k))
            kept.add(Kept(unitOf, lineOfUnit, rowOfUnit))
        }
        let free = PyList(now)
        let notes = try PyList(Py.list(sets.get("notes")))
        for c in try committed(project, truck, fixed, free, opts) {
            let u = c.unit
            let lower = c.lower
            let ld = try Py.map(lower.get("loaded"))
            let spin = Py.truthy(c.check.get("spin"))
            let ul = spin ? u.get("w") : u.get("l")
            let uw = spin ? u.get("l") : u.get("w")
            let x: Double = try d(ld.get("x")) + (d(ld.get("l")) - d(ul)) / 2
            let y: Double = try d(ld.get("y")) + (d(ld.get("w")) - d(uw)) / 2
            let z = try Values.add(ld.get("z"), ld.get("h"))
            let row = PyDict()
            row.put("x", x)
            row.put("y", y)
            row.put("z", z)
            row.put("l", ul)
            row.put("w", uw)
            row.put("h", u.get("h"))
            row.put("locked", true)
            row.put("unit", 1)
            row.put("line", 0)
            row.put("_info", Py.dict("tier", "upper", "on", lower.get("label"), "stack", c.check.get("status"),
                    "stack_reasons", c.check.get("reasons"), "committed", true))
            var i = -1
            for k in 0..<kept.size() {
                if kept.get(k).unit === lower {
                    i = k
                    break
                }
            }
            let lowerRow = PyDict(kept.get(i).row)
            lowerRow.put("_info", Py.dict("tier", "floor", "under", u.get("label"), "stack", c.check.get("status"),
                    "stack_reasons", c.check.get("reasons")))
            let lowerLine = try LoadPlan.line(asLoaded(lower, ld), Py.map(lower.get("capacity")), false)
            kept.set(i, Kept(lower, lowerLine, lowerRow))
            let upperLine = try LoadPlan.line(u, nil, true)
            kept.add(Kept(u, upperLine, row))
            for k in 0..<free.size() {
                let other = jValue(free.get(k))
                if (other as? PyDict) === u || Py.eq(other, u) {
                    free.removeAt(k)
                    break
                }
            }
            notes.add(jStr(u.get("label")) + " keeps its place on top of " + jStr(lower.get("label")) + ", which is already loaded.")
        }

        let laterFit = LaterFit(project, truck, later, seconds)

        let label = "Loading the pallets: "
        var then: Then? = nil
        if !later.isEmpty() {
            then = laterFit
        }
        let firstBest = try bestLayout(project, truck, kept, free, seconds, progress, label, false, then)
        let first = firstBest.best
        let unverified = firstBest.unverified
        notes.addAll(objects(firstBest.notes))
        var last = first
        if !later.isEmpty() {
            if first.later != nil {
                last = first.later!
            } else {
                last = try bestLayout(project, truck, keep(first), later, seconds, nil, "", false, nil).best
            }
        }
        let plan = last.plan
        plan.put("truck_id", truck.get("id"))
        let placements = try Py.list(plan.get("placements"))

        // ---- what is recorded as loaded is a fact: its own faults are reported, they do not void the plan
        let loadedLabels = JSet<AnyHashable>()
        for u in try Py.maps(fixed) {
            loadedLabels.add(hashed(u.get("label")))
        }
        let loadedSteps = JSet<AnyHashable>()
        for r in try Py.maps(placements) {
            let u = try Py.map(last.units.getChecked(index(r.get("line"))))
            if loadedLabels.contains(hashed(u.get("label"))) {
                loadedSteps.add(hashed(r.get("step")))
            }
        }
        let validation = try Py.map(plan.get("validation"))
        let recorded = PyList()
        let rest = PyList()
        for v in try Py.maps(validation.get("violations")) {
            if loadedSteps.contains(hashed(v.get("step"))) {
                recorded.add(v)
            } else {
                rest.add(v)
            }
        }
        if !recorded.isEmpty() {
            let counts = JMap<AnyHashable, Int>()
            for v in rest {
                let code = try Py.map(v).get("code")
                counts.merge(hashed(code), 1) { a, b in a + b }
            }
            for row in try Py.maps(validation.get("checks")) {
                var codes = JList<String>()
                for c in Planner.CHECKS {
                    if Py.eq(c.key, row.get("key")) {
                        codes = c.codes
                        break
                    }
                }
                var problems = 0
                for c in codes {
                    problems += counts.getOrDefault(hashed(c), 0)
                }
                row.put("problems", problems)
                row.put("ok", problems == 0)
            }
            validation.put("violations", rest)
            validation.put("violations_total", rest.size())
            validation.put("ok", rest.isEmpty())
            plan.put("valid", rest.isEmpty())
            let warnings = PyList()
            for w in try Py.maps(plan.get("warnings")) {
                if !(Py.eq(w.get("severity"), "danger") && loadedSteps.contains(hashed(w.get("step")))) {
                    warnings.add(w)
                }
            }
            for v in try Py.maps(recorded.subList(0, Swift.min(20, recorded.size()))) {
                warnings.insert(0, Py.dict("severity", "warning", "code", "recorded", "step", v.get("step"),
                        "message", "As recorded on the trailer: " + jStr(v.get("message"))))
            }
            plan.put("warnings", warnings)
        }

        // ---- one record per pallet
        let stepRows = JMap<AnyHashable, PyDict>()
        let stepOf = JMap<AnyHashable, Any?>()
        for r in try Py.maps(placements) {
            stepRows.put(hashed(r.get("step")), r)
            let u = try Py.map(last.units.getChecked(index(r.get("line"))))
            stepOf.put(hashed(u.get("label")), r.get("step"))
        }
        let unitsOut = PyList()
        let groups = JMap<String, PyList>()
        groups.put("fixed", fixed)
        groups.put("now", now)
        groups.put("later", later)
        for g in groups.entrySet() {
            let group: String = g.key
            for u in try Py.maps(g.value) {
                var found: PyDict? = lookup(last.info, u.get("label"))
                if !Py.truthy(found) {
                    found = lookup(first.info, u.get("label"))
                }
                if !Py.truthy(found) {
                    found = PyDict()
                }
                let i: PyDict = found!
                let step: Any? = stepOf.get(hashed(u.get("label"))) ?? nil
                var r: PyDict? = nil
                if Py.truthy(step) {
                    r = stepRows.get(hashed(step))
                }
                let warnings = PyList()
                if !Py.eq(u.get("weight_status"), "known") {
                    warnings.add("Gross weight not known: weight limits are not verified for this pallet.")
                }
                if Py.truthy(u.get("loose")) {
                    let c = try Py.map(Py.list(u.get("contents")).getChecked(0))
                    let sku: String = try Values.str(c.get("sku"))
                    let name: String = try Values.str(c.get("name"))
                    let said = try rstrip("Loose freight, not on a pallet: " + sku + " " + name)
                    warnings.add(said + ". It fits on no pallet of the project's pallet type.")
                }
                if Py.truthy(u.get("consolidation")) {
                    warnings.add("After consolidation: this pallet does not exist yet. Carry out and confirm the "
                            + "transfers before loading it.")
                }
                let source = u.get("dims_source")
                if isText(source, "estimate") || isText(source, "forecast") || isText(source, "proposed") {
                    warnings.add("Its size is an estimate: measure the finished pallet.")
                }
                if let fits = jValue(u.get("fits")) as? Bool, fits == false {
                    warnings.add("By estimate its boxes do not fit on one pallet: the outline is the tallest permitted pallet.")
                }
                if Py.eq(i.get("stack"), "unverified") {
                    let why = JList<String>()
                    if Py.truthy(i.get("stack_reasons")) {
                        for x in try Py.list(i.get("stack_reasons")) {
                            why.add(try Py.s(x))
                        }
                    }
                    warnings.add("UNVERIFIED stack: " + jJoin(" ", why))
                } else if Py.eq(i.get("stack"), "forecast") {
                    warnings.add("Forecast stack: confirm the stacking checks when both pallets are built.")
                }
                if Py.truthy(u.get("more_expected")) {
                    let more: String = try Values.str(u.get("more_expected"))
                    warnings.add("Still in packing: " + more + " more box(es) of its orders are not packed yet.")
                }
                let unplaced: Any? = Py.truthy(i.get("unplaced")) ? i.get("unplaced") : "space"
                let kind = u.get("kind")
                let stackReasons: Any? = Py.truthy(i.get("stack_reasons")) ? i.get("stack_reasons") : PyList()
                var reasonText: String? = nil
                if r == nil {
                    reasonText = lookup(Planner.UNPLACED_REASONS, unplaced)
                }
                let row = PyDict()
                row.put("label", u.get("label"))
                row.put("kind", kind)
                row.put("forecast", u.get("forecast"))
                row.put("group", group)
                row.put("reserved", group == "later" || isText(kind, "in_packing") || isText(kind, "forecast"))
                row.put("placed", r != nil)
                row.put("step", step)
                row.put("line", r != nil ? r!.get("line") : i.get("index"))
                row.put("tier", r != nil ? i.get("tier") : nil)
                row.put("on", r != nil ? i.get("on") : nil)
                row.put("under", r != nil ? i.get("under") : nil)
                row.put("stack", r != nil ? i.get("stack") : nil)
                row.put("stack_reasons", stackReasons)
                row.put("reason", r != nil ? nil : unplaced)
                row.put("reason_text", reasonText)
                row.put("gross_kg", u.get("gross_kg"))
                row.put("weight_status", u.get("weight_status"))
                row.put("dims_source", u.get("dims_source"))
                row.put("destination", u.get("destination"))
                row.put("stop", u.get("stop"))
                row.put("boxes", u.get("boxes"))
                row.put("product_volume_m3", u.get("product_volume_m3"))
                row.put("warnings", warnings)
                row.put("capacity", u.get("capacity"))
                row.put("loose", Py.truthy(u.get("loose")))
                row.put("consolidation", u.get("consolidation"))
                if r != nil {
                    for k in ["x", "y", "z", "l", "w", "h", "turn", "access"] {
                        row.put(k, try need(r!, k))
                    }
                    row.put("position", try need(r!, "instruction_parts"))
                    let rotated = try abs(d(r!.get("l")) - d(u.get("l"))) > 0.01
                    row.put("rotated", rotated)
                }
                if isText(u.get("kind"), "forecast") {
                    row.put("contents", u.get("contents"))
                    row.put("arrangement", u.get("arrangement"))
                }
                unitsOut.add(row)
            }
        }

        // a stack that was built and banded before loading goes into the trailer in one move
        let rows = JMap<String, PyDict>()
        for x in try Py.maps(unitsOut) {
            rows.put(try Warehouse.keyOf(x.get("label")), x)
        }
        let banded = PyDict()
        for members in groups.values() {
            for u in try Py.maps(members) {
                banded.put(try Warehouse.keyOf(u.get("label")), u.get("stacked_on"))
            }
        }
        for x in try Py.maps(unitsOut) {
            x.put("built", false)
        }
        for x in try Py.maps(unitsOut) {
            var lower: PyDict? = nil
            if Py.truthy(x.get("placed")) && Py.truthy(x.get("on")) {
                lower = try rows.get(Warehouse.keyOf(x.get("on")))
            }
            let below = try banded.get(Warehouse.keyOf(x.get("label")))
            if try Py.truthy(lower) && Py.truthy(below) && Warehouse.keyOf(below) == Warehouse.keyOf(lower!.get("label")) {
                x.put("built", true)
                lower!.put("built", true)
                let lowerLabel: String = jStr(lower!.get("label"))
                let upperLabel: String = jStr(x.get("label"))
                try Py.list(x.get("warnings")).add("Banded to " + lowerLabel + " before loading: the two go in as one stack.")
                try Py.list(lower!.get("warnings")).add("Carries " + upperLabel + ", banded to it before loading: the two go in as one stack.")
            }
        }
        let fp = try fingerprint(project, truck, sets)
        let ps = try Py.map(project.get("pallet_settings"))
        let waiting: Any? = sets.containsKey("waiting") ? sets.get("waiting") : 0
        let record = PyDict()
        record.put("id", plan.get("id"))
        record.put("created_at", try Warehouse.now())
        record.put("mode", mode)
        record.put("reserve", reserve)
        record.put("stack_mode", ps.get("stack_mode"))
        record.put("truck_id", truck.get("id"))
        record.put("fingerprint", fp.digest)
        record.put("snapshot", fp.snapshot)
        record.put("plan", plan)
        record.put("units", unitsOut)
        record.put("excluded", sets.get("excluded"))
        record.put("unverified", unverified)
        record.put("notes", notes)
        record.put("waiting_in_packing", waiting)
        record.put("metrics", try metrics(project, record))
        record.put("diff", try diff(Py.mapN(load.get("plan")), record))
        let elapsed = try perf() - t0
        let summary = try Py.map(plan.get("summary"))
        summary.put("runtime_s", Py.round(elapsed, 2))
        let m = try Py.map(record.get("metrics"))
        var looseAll = 0
        var looseIn = 0
        for u in try Py.maps(unitsOut) {
            if Py.truthy(u.get("loose")) {
                looseAll += 1
                looseIn += Py.truthy(u.get("placed")) ? 1 : 0
            }
        }
        let stacks = try Py.i(m.get("stacks"))
        let placedPallets: Int = try Py.i(m.get("placed_pallets")) - looseIn
        let plannedPallets: Int = try Py.i(m.get("planned_pallets")) - looseAll
        var statement = "Best valid pallet layout found in " + Py.fixed(elapsed, 1) + " s: "
        let placedText = String(placedPallets)
        let plannedCount = String(plannedPallets)
        let doubleText: String = jStr(m.get("double_stacked"))
        let stacksText = String(stacks)
        statement += placedText + " of " + plannedCount
        statement += " pallets, " + doubleText + " of them in " + stacksText + " double stack" + plural(stacks)
        if looseAll != 0 {
            let looseInText = String(looseIn)
            let looseAllText = String(looseAll)
            statement += ", and " + looseInText + " of " + looseAllText + " pieces of loose freight that fit on no pallet"
        }
        statement += ". A heuristic result, not a proven optimum."
        let g: PyDict? = try Py.mapN(m.get("volume_goal"))
        if Py.truthy(g) {
            let goalText = try cubicFeet(g!.get("goal_m3"))
            let plannedText = try cubicFeet(g!.get("planned_m3"))
            let reachedText = Py.fixed(try d(g!.get("reached")) * 100, 0)
            var shortText = ""
            if !Py.truthy(g!.get("met")) {
                shortText = ", " + (try cubicFeet(g!.get("short_m3"))) + " short"
            }
            let allText = try cubicFeet(g!.get("all_freight_m3"))
            let trucksText = Py.fixed(try d(g!.get("trucks_at_goal")), 2)
            statement += " Volume goal " + goalText + " of freight a truck: this plan carries "
            statement += plannedText + " (" + reachedText + "% of the goal"
            statement += shortText
            statement += "). All freight of this plan is " + allText + ": "
            statement += trucksText + " truckloads at the goal."
        }
        if Py.truthy(m.get("loose_stacked")) {
            let n = try Py.i(m.get("loose_stacked"))
            let bad = try Py.i(m.get("loose_stacked_unverified"))
            let nText = String(n)
            let standText: String = n != 1 ? "" : "s"
            statement += " " + nText + " piece" + plural(n) + " of loose freight stand" + standText + " on other loose "
            statement += "freight, as the manifest's stacking rules allow"
            if bad != 0 {
                let badText = String(bad)
                statement += "; for " + badText + " of them what the piece below can carry is NOT known (unverified)"
            }
            statement += ". Block, bar or strap stacked loose freight so it cannot tip or shift: the program does not "
            statement += "plan securement."
        }
        if !Py.truthy(plan.get("valid")) {
            statement = "This layout did NOT pass the independent checks and must not be used."
        }
        if Py.truthy(m.get("unverified_stacks")) {
            statement += " It contains " + jStr(m.get("unverified_stacks")) + " UNVERIFIED stack(s): not a validated double-stack arrangement."
        }
        var builtCount = 0
        var anyConsolidated = false
        var anyForecast = false
        for u in try Py.maps(unitsOut) {
            if !Py.truthy(u.get("placed")) {
                continue
            }
            builtCount += Py.truthy(u.get("built")) && Py.eq(u.get("tier"), "upper") ? 1 : 0
            if Py.truthy(u.get("consolidation")) {
                anyConsolidated = true
            }
            if Py.truthy(u.get("forecast")) && !Py.truthy(u.get("loose")) && !Py.truthy(u.get("consolidation")) {
                anyForecast = true
            }
        }
        if builtCount != 0 {
            let builtText = String(builtCount)
            let areText: String = builtCount != 1 ? "are" : "is"
            let goText: String = builtCount != 1 ? "go" : "goes"
            statement += " " + builtText + " stack" + plural(builtCount) + " of two " + areText
            statement += " built and banded before loading and " + goText + " in as one unit each."
        }
        if anyConsolidated {
            statement += " Consolidated pallets are shown as they will be after the approved transfers: confirm the "
                    + "transfers before loading them."
        }
        if anyForecast {
            statement += " Positions of pallets that are not finished are forecasts, not confirmed placements."
        }
        record.put("statement", statement)
        summary.put("result_statement", statement)
        return record
    }

    private static func cubicFeet(_ cubicMetres: Any?) throws -> String {
        return try Py.grouped(d(cubicMetres) * 35.3146667, 0) + " cu ft"
    }

    private static func rstrip(_ s: String) throws -> String {
        // PORT: Java walks back with `codePointBefore` and `Character.charCount`; here over the code points.
        let points = jCodePoints(s)
        var last = points.count
        var end = s.jLength()
        while end > 0 {
            let c = points[last - 1]
            if try !Values.isSpace(c) {
                break
            }
            end -= c >= 0x10000 ? 2 : 1
            last -= 1
        }
        return s.jSubstring(0, end)
    }

    private static func envelope(_ rows: PyList) throws -> Double {
        let volumes = PyList()
        for u in try Py.maps(rows) {
            let volume: Double = try d(need(u, "l")) * d(need(u, "w")) * d(need(u, "h"))
            volumes.add(volume)
        }
        return try d(Values.sum(volumes)) / 1e6
    }

    private static func total(_ rows: PyList, _ key: String) throws -> Any {
        let values = PyList()
        for u in try Py.maps(rows) {
            values.add(try need(u, key))
        }
        return try Values.sum(values)
    }

    private static func ratio(_ v: Any?, _ usable: Double) throws -> Any? {
        let r: Double = try usable != 0 ? Py.round(d(v) / usable, 4) : 0.0
        return r
    }

    private static func both(_ a: PyList, _ b: PyList) -> PyList {
        let out = PyList(a)
        out.addAll(b)
        return out
    }

    static func metrics(_ project: PyDict, _ record: PyDict) throws -> PyDict {
        let plan = try Py.map(need(record, "plan"))
        let units = try Py.list(need(record, "units"))
        let summary = try Py.map(need(plan, "summary"))
        let usable: Double = try Py.truthy(need(summary, "usable_volume_m3")) ? d(summary.get("usable_volume_m3")) : 0.0
        let truck = try Py.map(need(plan, "truck"))
        let floorArea = try d(need(truck, "length_cm")) * d(need(truck, "width_cm")) / 1e4
        let placed = PyList()
        let loaded = PyList()
        let ready = PyList()
        let reserved = PyList()
        let stacks = PyList()
        let looseUp = PyList()
        for u in try Py.maps(units) {
            if try !Py.truthy(need(u, "placed")) {
                continue
            }
            placed.add(u)
            let kind = try need(u, "kind")
            if Py.eq(kind, "loaded") {
                loaded.add(u)
            }
            if Py.eq(kind, "ready") {
                ready.add(u)
            }
            if Py.eq(kind, "in_packing") || Py.eq(kind, "forecast") {
                reserved.add(u)
            }
            if try Py.eq(need(u, "tier"), "upper") {
                (Py.truthy(u.get("loose")) ? looseUp : stacks).add(u)
            }
        }
        let goal = try Py.map(project.get("pallet_settings")).get("volume_goal_m3")
        var goalInfo: PyDict? = nil
        if Py.truthy(goal) {
            let inTruck = try total(placed, "product_volume_m3")
            let everything = try total(units, "product_volume_m3")
            let shortBy = try Values.sub(goal, inTruck)
            let info = PyDict()
            info.put("goal_m3", goal)
            info.put("planned_m3", try Values.round(inTruck, 4))
            let reached: Double = try Py.round(d(inTruck) / d(goal), 4)
            info.put("reached", reached)
            let short: Any = try Values.gt(shortBy, 0.0) ? shortBy : 0.0
            info.put("short_m3", try Values.round(short, 4))
            info.put("all_freight_m3", try Values.round(everything, 4))
            let trucksAtGoal: Double = try Py.round(d(everything) / d(goal), 3)
            info.put("trucks_at_goal", trucksAtGoal)
            let met: Bool = try d(inTruck) >= d(goal) - 1e-9
            info.put("met", met)
            goalInfo = info
        }
        var looseUnverified = 0
        for u in try Py.maps(looseUp) {
            looseUnverified += try Py.eq(need(u, "stack"), "verified") ? 0 : 1
        }
        var unverifiedStacks = 0
        var forecastStacks = 0
        for u in try Py.maps(stacks) {
            unverifiedStacks += try Py.eq(need(u, "stack"), "unverified") ? 1 : 0
            forecastStacks += try Py.eq(need(u, "stack"), "forecast") ? 1 : 0
        }
        let floor = PyList()
        for u in try Py.maps(placed) {
            if !Py.eq(u.get("tier"), "upper") {
                let area: Double = try d(need(u, "l")) * d(need(u, "w"))
                floor.add(area)
            }
        }
        let loadable = both(loaded, ready)
        let out = PyDict()
        out.put("planned_pallets", units.size())
        out.put("placed_pallets", placed.size())
        out.put("unplaced_pallets", units.size() - placed.size())
        out.put("loaded_pallets", loaded.size())
        out.put("ready_pallets", ready.size())
        out.put("reserved_positions", reserved.size())
        out.put("pallets_remaining_to_load", ready.size())
        out.put("stacks", stacks.size())
        out.put("double_stacked", 2 * stacks.size())
        out.put("single_stacked", placed.size() - 2 * stacks.size())
        out.put("volume_goal", goalInfo)
        out.put("loose_stacked", looseUp.size())
        out.put("loose_stacked_unverified", looseUnverified)
        out.put("unverified_stacks", unverifiedStacks)
        out.put("forecast_stacks", forecastStacks)
        out.put("floor_positions", placed.size() - stacks.size())
        var floorUse: Double = 0.0
        if floorArea != 0 {
            floorUse = try Py.round(d(Values.sum(floor)) / 1e4 / floorArea, 4)
        }
        out.put("floor_utilization", floorUse)
        // pallet outlines against the trailer: includes the air inside each pallet's outline
        let envelopeCube = PyDict()
        envelopeCube.put("actual", try ratio(envelope(loaded), usable))
        envelopeCube.put("loadable_now", try ratio(envelope(loadable), usable))
        envelopeCube.put("forecast_final", try ratio(envelope(placed), usable))
        out.put("envelope_cube", envelopeCube)
        // boxes only: each box is counted once, never together with its pallet's outline
        let productCube = PyDict()
        productCube.put("actual", try ratio(total(loaded, "product_volume_m3"), usable))
        productCube.put("loadable_now", try ratio(total(loadable, "product_volume_m3"), usable))
        productCube.put("forecast_final", try ratio(total(placed, "product_volume_m3"), usable))
        out.put("product_cube", productCube)
        let productVolume = PyDict()
        productVolume.put("actual", try Values.round(total(loaded, "product_volume_m3"), 4))
        productVolume.put("loadable_now", try Values.round(total(loadable, "product_volume_m3"), 4))
        productVolume.put("forecast_final", try Values.round(total(placed, "product_volume_m3"), 4))
        out.put("product_volume_m3", productVolume)
        let boxes = PyDict()
        boxes.put("actual", try total(loaded, "boxes"))
        boxes.put("loadable_now", try total(loadable, "boxes"))
        boxes.put("forecast_final", try total(placed, "boxes"))
        out.put("boxes", boxes)
        out.put("reserved_volume_m3", Py.round(try envelope(reserved), 4))
        out.put("remaining_volume_m3", try need(summary, "remaining_volume_m3"))
        out.put("remaining_length_cm", try need(summary, "remaining_length_cm"))
        out.put("load_length_cm", try need(summary, "load_length_cm"))
        out.put("payload_utilization", try need(summary, "payload_utilization"))
        out.put("loaded_weight_kg", try need(summary, "loaded_weight_kg"))
        out.put("weight_status", try need(summary, "weight_status"))
        out.put("front_rear", try need(summary, "front_rear"))
        out.put("left_right", try need(summary, "left_right"))
        out.put("excluded_pallets", try Py.list(need(record, "excluded")).size())
        return out
    }

    private static func orNull(_ v: Any?) -> Any? {
        return Py.truthy(v) ? v : nil
    }

    /** What changes for each pallet between the approved plan and a new one. */
    static func diff(_ old: PyDict?, _ fresh: PyDict) throws -> PyDict {
        if !Py.truthy(old) {
            return Py.dict("first", true, "changes", PyList(), "summary", "First plan for this load.")
        }
        let before = JMap<AnyHashable, PyDict>()
        for u in try Py.maps(need(old!, "units")) {
            before.put(hashed(try need(u, "label")), u)
        }
        let changes = PyList()
        for u in try Py.maps(need(fresh, "units")) {
            let label = try need(u, "label")
            let earlier: PyDict? = before.remove(hashed(label))
            guard let b = earlier else {
                if try !Py.truthy(need(u, "forecast")) || Py.eq(need(u, "kind"), "in_packing") {
                    let room: String = try Py.truthy(need(u, "placed")) ? "" : " (no room for it)"
                    changes.add(Py.dict("label", label, "change", "added", "text", "New in the plan" + room))
                }
                continue
            }
            let was = try Py.truthy(need(b, "placed"))
            let `is` = try Py.truthy(need(u, "placed"))
            if was && !`is` {
                changes.add(Py.dict("label", label, "change", "unplaced", "text", "No longer has a place"))
            } else if !was && `is` {
                changes.add(Py.dict("label", label, "change", "placed", "text", "Has a place now"))
            } else if `is` {
                var moved = false
                for k in ["x", "y", "z"] {
                    if try abs(d(need(b, k)) - d(need(u, k))) > 0.5 {
                        moved = true
                        break
                    }
                }
                let turned = try abs(d(need(b, "l")) - d(need(u, "l"))) > 0.5
                if !Py.eq(orNull(b.get("on")), orNull(u.get("on"))) {
                    var text = "Now on the floor"
                    if Py.truthy(u.get("on")) {
                        text = "Now on top of " + (try Values.str(u.get("on")))
                    }
                    changes.add(Py.dict("label", label, "change", "stack", "text", text))
                } else if moved || turned {
                    let also: String = turned ? " and turned" : ""
                    changes.add(Py.dict("label", label, "change", "moved", "text", "Different position" + also))
                } else if try !Py.eq(need(b, "step"), need(u, "step")) {
                    let from: String = try Values.str(b.get("step"))
                    let to: String = try Values.str(u.get("step"))
                    changes.add(Py.dict("label", label, "change", "sequence",
                            "text", "Step " + from + " becomes step " + to))
                }
            }
        }
        for e in before.entrySet() {
            let b = e.value
            if try !Py.truthy(need(b, "forecast")) || Py.eq(need(b, "kind"), "in_packing") {
                changes.add(Py.dict("label", unhashed(e.key), "change", "removed", "text", "No longer in the plan"))
            }
        }
        let summary: String = changes.isEmpty() ? "No pallet changes position." : String(changes.size()) + " pallet(s) change."
        return Py.dict("first", false, "changes", changes, "summary", summary)
    }

    private static func isFuture(_ label: String) -> Bool {
        return label.hasPrefix("FUT-")
    }

    /** Does the approved plan still describe the pallets? `{"needs_review", "reasons"}`. */
    static func review(_ project: PyDict) throws -> PyDict {
        let approved: PyDict? = try Py.mapN(Py.map(project.get("load")).get("plan"))
        if !Py.truthy(approved) {
            return Py.dict("needs_review", false, "reasons", PyList())
        }
        let record: PyDict = approved!
        var selected: PyDict? = nil
        for t in try Py.maps(project.get("trucks")) {
            if try Py.eq(t.get("id"), need(record, "truck_id")) {
                selected = t
                break
            }
        }
        guard let truck = selected else {
            return Py.dict("needs_review", true, "reasons", Py.listOf("The truck of this plan is no longer in the project."))
        }
        let reasons = JList<String>()
        let planned = try Py.map(Py.map(need(record, "plan")).get("truck"))
        for k in Planner.HASH_TRUCK_FIELDS {
            if try !Py.eq(need(truck, k), planned.get(k)) {
                reasons.add("The truck was changed.")
                break
            }
        }
        let mode = try Py.s(need(record, "mode"))
        let sets = try collect(project, mode, Py.truthy(need(record, "reserve")), truck.get("id"))
        let now = try fingerprint(project, truck, sets).snapshot
        let old = try Py.map(need(record, "snapshot"))
        let units = try Py.list(need(record, "units"))
        let stacked = JSet<AnyHashable>()
        for u in try Py.maps(units) {
            if Py.truthy(u.get("on")) || Py.truthy(u.get("under")) {
                stacked.add(hashed(try need(u, "label")))
            }
        }
        for e in now.entrySet() {
            let label: String = e.key
            let n = try Py.map(e.value)
            let earlier: PyDict? = try Py.mapN(old.get(label))
            let real = !isFuture(label)
            guard let o = earlier else {
                if real {
                    let ready: String = Py.eq(n.get("kind"), "ready") ? " (it is ready to load)." : "."
                    reasons.add(label + " is not in the plan yet" + ready)
                }
                continue
            }
            if try Py.eq(n.get("kind"), "loaded") && !Py.eq(need(o, "kind"), "loaded") {
                var row: PyDict? = nil
                for u in try Py.maps(units) {
                    if try Py.eq(need(u, "label"), label) {
                        row = u
                        break
                    }
                }
                var elsewhere = !Py.truthy(row)
                if !elsewhere {
                    elsewhere = try !Py.truthy(need(row!, "placed"))
                }
                if !elsewhere {
                    let pos = try Py.list(n.get("pos"))
                    let axes = JList<String>.of("x", "y", "z")
                    var k = 0
                    while k < axes.length && k < pos.size() {
                        if try abs(d(need(row!, axes[k])) - d(pos.get(k))) > 0.5 {
                            elsewhere = true
                            break
                        }
                        k += 1
                    }
                }
                if elsewhere {
                    reasons.add(label + " was loaded at a different position than planned.")
                }
                continue
            }
            var resized = false
            for k in ["l", "w", "h"] {
                if try abs(d(n.get(k)) - d(need(o, k))) > 0.05 {
                    resized = true
                    break
                }
            }
            if resized {
                reasons.add("The size of " + label + " changed.")
            } else if try !Py.eq(n.get("gross_kg"), need(o, "gross_kg")) {
                reasons.add("The weight of " + label + " changed.")
            } else if try stacked.contains(hashed(label)) && !sameStacking(n, o) {
                reasons.add("The stacking information of " + label + " changed.")
            } else if try !Py.eq(n.get("kind"), need(o, "kind")) && mode == "by_packed" && Py.eq(n.get("kind"), "ready") {
                reasons.add(label + " became ready to load.")
            }
            if try Py.eq(n.get("kind"), "loaded") && Py.eq(need(o, "kind"), "loaded") && !Py.eq(n.get("pos"), need(o, "pos")) {
                reasons.add("The recorded position of " + label + " changed.")
            }
        }
        let futureOld = JList<String>()
        let futureNew = JList<String>()
        for k in old.keySet() {
            if !now.containsKey(k) && !isFuture(k) {
                reasons.add(k + " is no longer available (removed, emptied, or marked as an exception).")
            }
            if isFuture(k) {
                futureOld.add(k)
            }
        }
        for k in now.keySet() {
            if isFuture(k) {
                futureNew.add(k)
            }
        }
        futureOld.sort { a, b in Json.compareCodePoints(a, b) }
        futureNew.sort { a, b in Json.compareCodePoints(a, b) }
        var forecastChanged = !futureOld.equals(futureNew)
        if !forecastChanged {
            for k in futureNew {
                if try old.containsKey(k)
                        && abs(d(Py.map(now.get(k)).get("h")) - d(need(Py.map(old.get(k)), "h"))) > 0.05 {
                    forecastChanged = true
                    break
                }
            }
        }
        if forecastChanged {
            reasons.add("The freight that is not on pallets yet changed, so the forecast pallets changed.")
        }
        let distinct = unique(reasons)
        return Py.dict("needs_review", !distinct.isEmpty(),
                "reasons", PyList(distinct.subList(0, Swift.min(40, distinct.size()))))
    }

    // PORT: helper. The three comparisons of the stacking information in `review`, in the Java's
    // order, taken out of its long condition.
    private static func sameStacking(_ n: PyDict, _ o: PyDict) throws -> Bool {
        if try !Py.eq(n.get("cap"), need(o, "cap")) {
            return false
        }
        if try !Py.eq(n.get("cap_status"), need(o, "cap_status")) {
            return false
        }
        return try Py.eq(n.get("may_top"), need(o, "may_top"))
    }

    // --------------------------------------------------------------------- trailer fit of a consolidation

    /**
     * Which of these pallets may be set on which, by the stacking checks: for consolidation by
     * stacking whole pallets. Height is checked against the selected truck when there is one.
     */
    static func stackPairs(_ project: PyDict, _ pallets: PyList) throws -> Palletize.Stacking {
        let truck: PyDict? = try Py.truthy(project.get("trucks")) ? activeTruck(project) : nil
        let opts = try Planner.packOptions(Py.map(project.get("settings")))
        let units = PyList()
        for p in try Py.maps(pallets) {
            let v = try Warehouse.view(project, p)
            if v.get("height_cm") != nil {
                units.add(try unit(project, p, v, Py.eq(p.get("packing_status"), "packed") ? "ready" : "in_packing"))
            }
        }
        let matched = try match(project, truck, units, opts)
        let pairs = PyList()
        for x in try Py.maps(matched.pairs) {
            let lower = try Py.map(x.get("lower")).get("label")
            let upper = try Py.map(x.get("upper")).get("label")
            pairs.add(Py.dict("lower", lower, "upper", upper,
                    "status", x.get("status"), "reasons", x.get("reasons")))
        }
        return Palletize.Stacking(pairs, matched.unverified)
    }

    private static func countAsVerified(_ u: PyDict) throws {
        let cap = try Py.map(u.get("capacity"))
        if Py.eq(cap.get("status"), "unverified") && cap.get("kg") != nil {
            let stated = PyDict(cap)
            stated.put("status", "verified")
            u.put("capacity", stated)
        }
    }

    /**
     * How the project's pallets load into the selected truck when the chosen pallets are replaced
     * by a consolidation's result (`results`; null = as they are). Quick, and a forecast:
     * stacks count wherever the figures allow them, built or not.
     */
    static func trailerFit(_ project: PyDict, _ chosen: PyList, _ results: PyList?) throws -> PyDict {
        let truck = try activeTruck(project)
        let s = try Py.map(project.get("pallet_settings"))
        let skip = JSet<String>()
        if results != nil {
            for p in try Py.maps(chosen) {
                skip.add(try Warehouse.keyOf(p.get("label")))
            }
        }
        _ = try Palletize.refresh(project)
        let units = PyList()
        for p in try Py.maps(project.get("pallets")) {
            if Py.eq(p.get("state"), "empty") || !Py.truthy(p.get("contents")) || Py.truthy(p.get("exception"))
                    || Py.truthy(p.get("loaded")) {
                continue
            }
            if try skip.contains(Warehouse.keyOf(p.get("label"))) {
                continue
            }
            let v = try Warehouse.view(project, p)
            if v.get("height_cm") == nil {
                continue
            }
            let u = try unit(project, p, v, "ready")
            try countAsVerified(u)
            units.add(u)
        }
        let base = try Warehouse.baseOf(project, Py.map(chosen.getChecked(0)))
        let byId = try Warehouse.linesById(project)
        if Py.truthy(results) {
            for r in try Py.maps(results!) {
                let u: PyDict
                if try Py.truthy(need(r, "unchanged")) {
                    let p = try Warehouse.find(project, need(r, "label"))
                    u = try unit(project, p, Warehouse.view(project, p), "ready")
                    if u.get("l") == nil {
                        continue
                    }
                } else {
                    let boxes = try Py.list(need(r, "boxes"))
                    let m: PyDict = try Py.truthy(r.get("metrics")) ? Py.map(r.get("metrics"))
                            : Palletize.measure(project, base, boxes)
                    let cap = try Palletize.derivedCapacity(project, base, boxes, d(s.get("min_top_coverage")))
                    let lines = PyList()
                    for k in try Py.map(need(r, "contents")).keySet() {
                        lines.add(try lineOf(byId, k))
                    }
                    let kg: Double? = cap.kg
                    let capacity = PyDict()
                    capacity.put("kg", kg)
                    capacity.put("status", kg != nil && kg! == 0 ? "no" : (kg != nil ? "verified" : "unverified"))
                    capacity.put("reason", cap.why)
                    let made = PyDict()
                    made.put("label", try need(r, "label"))
                    made.put("kind", "ready")
                    made.put("forecast", false)
                    made.put("l", try need(r, "length_cm"))
                    made.put("w", try need(r, "width_cm"))
                    made.put("h", try need(r, "height_cm"))
                    made.put("dims_source", "proposed")
                    made.put("gross_kg", try need(m, "gross_kg"))
                    made.put("weight_status", m.get("gross_kg") != nil ? "known" : "partial")
                    made.put("destination", try oneDestination(lines))
                    made.put("stop", try smallestStop(lines))
                    made.put("categories", try categoriesOf(lines))
                    made.put("capacity", capacity)
                    made.put("may_top", true)
                    made.put("boxes", try need(m, "boxes"))
                    made.put("product_volume_m3", try need(m, "product_volume_m3"))
                    made.put("more_expected", 0)
                    made.put("fits", true)
                    made.put("loaded", nil)
                    u = made
                }
                try countAsVerified(u)
                units.add(u)
            }
        }
        if units.isEmpty() {
            return Py.dict("loaded_pallets", 0, "total_pallets", 0, "loaded_boxes", 0, "loaded_product_m3", 0.0, "stacks", 0,
                    "load_length_cm", 0.0, "product_cube", 0.0)
        }
        let best = try bestLayout(project, truck, JList<Kept>(), units, 0.8, nil, "", true, nil).best
        let plan = best.plan
        let summary = try Py.map(plan.get("summary"))
        let done = PyList()
        for r in try Py.maps(plan.get("placements")) {
            done.add(try best.units.getChecked(index(r.get("line"))))
        }
        let usable: Double = try Py.truthy(summary.get("usable_volume_m3")) ? d(summary.get("usable_volume_m3")) : 1.0
        let volume = try total(done, "product_volume_m3")
        var stacks = 0
        for i in best.info.values() {
            stacks += Py.eq(i.get("tier"), "upper") ? 1 : 0
        }
        let cube: Double = try Py.round(d(volume) / usable, 4)
        let out = PyDict()
        out.put("loaded_pallets", done.size())
        out.put("total_pallets", units.size())
        out.put("loaded_boxes", try total(done, "boxes"))
        out.put("loaded_product_m3", try Values.round(volume, 4))
        out.put("product_cube", cube)
        out.put("stacks", stacks)
        out.put("load_length_cm", summary.get("load_length_cm"))
        out.put("valid", plan.get("valid"))
        return out
    }

    // ------------------------------------------------------------------------------- decisions
    private static func version(_ record: PyDict, _ n: Any?, _ reason: String) throws -> PyDict {
        let m = try Py.map(need(record, "metrics"))
        let positions = PyDict()
        for u in try Py.maps(need(record, "units")) {
            if try Py.truthy(need(u, "placed")) {
                let label = try Py.s(need(u, "label"))
                positions.put(label, try pick(u, "step", "x", "y", "z", "l", "w", "h", "on", "kind"))
            }
        }
        let difference = try Py.map(need(record, "diff"))
        let changes = try Py.list(need(difference, "changes"))
        let out = PyDict()
        out.put("n", n)
        out.put("at", try Warehouse.now())
        out.put("plan_id", try need(record, "id"))
        out.put("reason", reason)
        out.put("mode", try need(record, "mode"))
        out.put("reserve", try need(record, "reserve"))
        out.put("stack_mode", try need(record, "stack_mode"))
        out.put("placed_pallets", try need(m, "placed_pallets"))
        out.put("planned_pallets", try need(m, "planned_pallets"))
        out.put("stacks", try need(m, "stacks"))
        out.put("product_cube", try need(Py.map(need(m, "product_cube")), "forecast_final"))
        out.put("envelope_cube", try need(Py.map(need(m, "envelope_cube")), "forecast_final"))
        out.put("changes", PyList(changes.subList(0, Swift.min(200, changes.size()))))
        out.put("summary", try need(difference, "summary"))
        out.put("positions", positions)
        return out
    }

    static func aLoadDecide(_ project: PyDict, _ a: PyDict) throws -> String {
        let load = try Py.map(project.get("load"))
        let waiting: PyDict? = try Py.mapN(load.get("pending"))
        if !Py.truthy(waiting) {
            throw Warehouse.WarehouseError("There is no new plan waiting for approval.")
        }
        let pending: PyDict = waiting!
        if Py.eq(a.get("decision"), "reject") {
            load.put("pending", nil)
            return Py.truthy(load.get("plan")) ? "The new plan was rejected. The approved plan stays as it was."
                    : "The plan was rejected."
        }
        if !Py.eq(a.get("decision"), "approve") {
            throw Warehouse.WarehouseError("Approve or reject the plan.")
        }
        if try !Py.truthy(need(Py.map(need(pending, "plan")), "valid")) {
            throw Warehouse.WarehouseError("This plan did not pass the independent checks and cannot be approved.")
        }
        let versions = try Py.list(load.get("versions"))
        var n: Any = 1
        if Py.truthy(versions) {
            n = try Values.add(need(Py.map(versions.get(versions.size() - 1)), "n"), 1)
        }
        let given = a.get("reason")
        let said: Any? = Py.truthy(given) ? given : (Py.eq(n, 1) ? "First plan" : "Replanned")
        let reason: String = try Labels.first(Values.str(said), 300)
        let all = PyList(versions)
        all.add(try version(pending, n, reason))
        load.put("versions", PyList(all.subList(Swift.max(0, all.size() - Warehouse.MAX_VERSIONS), all.size())))
        pending.put("version", n)
        load.put("plan", pending)
        load.put("pending", nil)
        let nText: String = try Values.str(n)
        try Warehouse.event(project, "plan_approved", "Loading plan version " + nText + " approved (" + reason + ").")
        return "Loading plan version " + nText + " is approved. Pallets on it are assigned; none is loaded until it is confirmed."
    }

    static func aLoadClear(_ project: PyDict, _ a: PyDict) throws -> String {
        let load = try Py.map(project.get("load"))
        load.put("pending", nil)
        load.put("plan", nil)
        return "The loading plan was removed. Recorded loaded pallets are kept."
    }

    /**
     * Why a pallet cannot be where it is said to be: outside the trailer, or where another loaded
     * pallet or a built-in structure already is.
     */
    private static func geometryProblems(_ project: PyDict, _ truck: PyDict, _ pallet: PyDict,
                                         _ box: PyDict) throws -> JList<String> {
        let eff = try Planner.effectiveTruck(truck)
        let out = JList<String>()
        let x = try d(box.get("x"))
        let y = try d(box.get("y"))
        let z = try d(box.get("z"))
        let l = try d(box.get("l"))
        let w = try d(box.get("w"))
        let h = try d(box.get("h"))
        // PORT: the Java's one long condition, in its order, a part at a time
        var outside = x < -0.01 || y < -0.01
        if !outside {
            outside = try x + l > d(truck.get("length_cm")) + 0.01
        }
        if !outside {
            outside = y + w > eff.width + 0.01
        }
        if !outside {
            outside = try z + h > d(truck.get("height_cm")) + 0.01
        }
        if outside {
            out.add("That position reaches outside the trailer.")
        }
        for other in try Py.maps(project.get("pallets")) {
            let recorded: PyDict? = try Py.mapN(other.get("loaded"))
            if other === pallet || !Py.truthy(recorded) {
                continue
            }
            let o: PyDict = recorded!
            if !Py.eq(o.get("truck_id"), truck.get("id")) {
                continue
            }
            var hit = try x < d(o.get("x")) + d(o.get("l")) - 0.01 && x + l > d(o.get("x")) + 0.01
            if hit {
                hit = try y < d(o.get("y")) + d(o.get("w")) - 0.01 && y + w > d(o.get("y")) + 0.01
            }
            if hit {
                hit = try z < d(o.get("z")) + d(o.get("h")) - 0.01 && z + h > d(o.get("z")) + 0.01
            }
            if hit {
                out.add("That position overlaps " + jStr(other.get("label")) + ", which is recorded as loaded there.")
            }
        }
        for st in try Py.maps(truck.get("structures")) {
            var hit = try x < d(st.get("x_cm")) + d(st.get("length_cm")) - 0.01 && x + l > d(st.get("x_cm")) + 0.01
            if hit {
                hit = try y < d(st.get("y_cm")) + d(st.get("width_cm")) - 0.01 && y + w > d(st.get("y_cm")) + 0.01
            }
            if hit {
                hit = try z < d(st.get("z_cm")) + d(st.get("height_cm")) - 0.01 && z + h > d(st.get("z_cm")) + 0.01
            }
            if hit {
                var name: String
                if Py.truthy(st.get("name")) {
                    name = jStr(st.get("name"))
                } else {
                    name = try Py.s(st.get("kind")).jReplace("_", " ")
                }
                out.add("That position reaches into " + name + ".")
            }
        }
        return out
    }

    private static func with(_ a: PyDict, _ key: String, _ value: Any?) -> PyDict {
        let out = PyDict(a)
        out.put(key, value)
        return out
    }

    /**
     * Confirm a pallet as loaded. A stack that was built and banded before loading is one move:
     * confirming either of its pallets confirms both, the lower one first.
     */
    static func aConfirmLoad(_ project: PyDict, _ a: PyDict) throws -> String {
        let record: PyDict? = try Py.mapN(Py.map(project.get("load")).get("plan"))
        let pallet = try Warehouse.find(project, a.get("label"))
        var onTop: PyDict? = nil
        if Py.truthy(pallet.get("stacked_on")) {
            onTop = pallet
        } else {
            for p in try Py.maps(project.get("pallets")) {
                if try Py.truthy(p.get("stacked_on"))
                        && Warehouse.keyOf(p.get("stacked_on")) == Warehouse.keyOf(pallet.get("label")) {
                    onTop = p
                    break
                }
            }
        }
        var row: PyDict? = nil
        for u in try Py.maps(unitsOf(record)) {
            if try Warehouse.keyOf(need(u, "label")) == Warehouse.keyOf(pallet.get("label")) {
                row = u
                break
            }
        }
        if onTop == nil && Py.truthy(row) && Py.truthy(row!.get("built")) && !Py.truthy(pallet.get("loaded"))
                && a.get("actual") == nil {
            let other: Any? = Py.truthy(row!.get("on")) ? row!.get("on") : row!.get("under")
            let otherText: String = try Values.str(other)
            var text = "The plan shows " + jStr(pallet.get("label")) + " banded in one stack with "
            text += otherText + ", and that stack is not "
            text += "confirmed as built. Confirm the stacks in Consolidation first, or make a new plan."
            throw Warehouse.WarehouseError(text)
        }
        if onTop == nil || Py.truthy(onTop!.get("loaded")) {
            return try confirmOne(project, a, false)
        }
        let upper: PyDict = onTop!
        let lower = try Warehouse.find(project, upper.get("stacked_on"))
        let actual = a.get("actual")
        if Py.truthy(lower.get("loaded")) {                         // the lower one went in by itself earlier: only the upper is left
            return try confirmOne(project, with(a, "label", upper.get("label")), false)
        }
        let lowerLabel: String = jStr(lower.get("label"))
        let upperLabel: String = jStr(upper.get("label"))
        if actual == nil {
            var top: PyDict? = nil
            for u in try Py.maps(unitsOf(record)) {
                if try Warehouse.keyOf(need(u, "label")) == Warehouse.keyOf(upper.get("label")) {
                    top = u
                }
            }
            var shown = Py.truthy(top) && Py.truthy(top!.get("built")) && Py.truthy(top!.get("placed"))
            if shown {
                shown = try Warehouse.keyOf(top!.get("on")) == Warehouse.keyOf(lower.get("label"))
            }
            if !shown {
                throw Warehouse.WarehouseError(upperLabel + " is banded on top of " + lowerLabel
                        + ", but the approved plan does not "
                        + "show them as one stack. Make a new plan first.")
            }
            _ = try confirmOne(project, Py.dict("label", lower.get("label")), false)
            _ = try confirmOne(project, Py.dict("label", upper.get("label")), true)
        } else {
            let `where` = try Py.map(actual)
            _ = try confirmOne(project, Py.dict("label", lower.get("label"), "actual", with(`where`, "on", "")), false)
            _ = try confirmOne(project, Py.dict("label", upper.get("label"), "actual", with(`where`, "on", lower.get("label"))), false)
        }
        try Warehouse.event(project, "loaded_stack", lowerLabel + " with " + upperLabel
                + " banded on top went in as one stack.", Py.dict("labels", Py.listOf(lower.get("label"), upper.get("label"))))
        let ending: String = actual == nil ? "." : ", recorded where it was actually put. Review the rest of the plan."
        return lowerLabel + " with " + upperLabel + " banded on top is confirmed as loaded: one stack" + ending
    }

    /**
     * The loader confirms that a pallet is physically on the trailer.
     *
     * Without `actual` it is where the approved plan put it, and it must be the next
     * pallet of the loading sequence. With `actual` (`x_cm` from the front wall,
     * `y_cm` from the left wall, `rotated`, `on`: label of the pallet below, or
     * empty for the floor) the real position is recorded instead, and the rest of the plan is to
     * be reviewed.
     */
    static func confirmOne(_ project: PyDict, _ a: PyDict, _ inStack: Bool) throws -> String {
        let record: PyDict? = try Py.mapN(Py.map(project.get("load")).get("plan"))
        let pallet = try Warehouse.find(project, a.get("label"))
        let label: String = jStr(pallet.get("label"))
        let key: String = try Warehouse.keyOf(pallet.get("label"))
        if Py.truthy(pallet.get("loaded")) {
            throw Warehouse.WarehouseError(label + " is already recorded as loaded.")
        }
        if Py.truthy(pallet.get("exception")) {
            throw Warehouse.WarehouseError(label + " is marked as an exception. Clear the exception before loading it.")
        }
        if !Py.eq(pallet.get("packing_status"), "packed") || !Py.truthy(pallet.get("contents")) {
            throw Warehouse.WarehouseError(label + " is still in packing. Only a completed pallet can be loaded: mark it as "
                    + "Packed first.")
        }
        let truck = try activeTruck(project)
        if try Py.truthy(record) && !Py.eq(need(record!, "truck_id"), truck.get("id")) {
            throw Warehouse.WarehouseError("The approved plan is for another truck. Select that truck, or make a new plan.")
        }
        var planned: PyDict? = nil
        for u in try Py.maps(unitsOf(record)) {
            if try Warehouse.keyOf(need(u, "label")) == key {
                planned = u
                break
            }
        }
        if Py.truthy(planned) && Py.truthy(planned!.get("consolidation")) {
            throw Warehouse.WarehouseError("The plan shows " + label + " as it will be after an approved consolidation, and the transfers "
                    + "are not confirmed. Confirm the consolidation first, then plan again.")
        }
        _ = try Palletize.refresh(project)
        let v = try Warehouse.view(project, pallet)
        var highest: Any? = nil
        for p in try Py.maps(project.get("pallets")) {
            if Py.truthy(p.get("loaded")) {
                let recorded = try need(Py.map(p.get("loaded")), "seq")
                if try highest == nil || Values.gt(recorded, highest) {
                    highest = recorded
                }
            }
        }
        let seq = try Values.add(highest == nil ? 0 : highest, 1)
        let actual = a.get("actual")
        if actual == nil {
            if !Py.truthy(record) {
                throw Warehouse.WarehouseError("There is no approved loading plan. Make and approve a plan, or record where the "
                        + "pallet was actually put.")
            }
            let units = try Py.list(need(record!, "units"))
            var onPlan: PyDict? = nil
            for u in try Py.maps(units) {
                if try Warehouse.keyOf(need(u, "label")) == key {
                    onPlan = u
                    break
                }
            }
            var noPlace = onPlan == nil
            if !noPlace {
                noPlace = try !Py.truthy(need(onPlan!, "placed"))
            }
            if noPlace {
                throw Warehouse.WarehouseError(label + " has no position on the approved plan. Make a new plan, or record where "
                        + "it was actually put.")
            }
            let unit: PyDict = onPlan!
            var changed = v.get("height_cm") == nil
            if !changed {
                let a1 = try d(v.get("length_cm"))
                let a2 = try d(v.get("width_cm"))
                let b1 = try d(need(unit, "l"))
                let b2 = try d(need(unit, "w"))
                changed = abs(jMin(a1, a2) - jMin(b1, b2)) > 0.5 || abs(jMax(a1, a2) - jMax(b1, b2)) > 0.5
                if !changed {
                    changed = try abs(d(v.get("height_cm")) - d(need(unit, "h"))) > 0.5
                }
            }
            if changed {
                throw Warehouse.WarehouseError("The size of " + label + " changed after the plan was made. Replan before loading it.")
            }
            let loaded = JSet<String>()
            for p in try Py.maps(project.get("pallets")) {
                if Py.truthy(p.get("loaded")) {
                    loaded.add(try Warehouse.keyOf(p.get("label")))
                }
            }
            let sequence = PyList()
            for u in try Py.maps(units) {
                if try Py.truthy(need(u, "placed")) {
                    sequence.add(u)
                }
            }
            var first: PyDict? = nil
            for u in try Py.maps(byStep(sequence)) {
                if try !loaded.contains(Warehouse.keyOf(need(u, "label"))) {
                    first = u
                    break
                }
            }
            if try first != nil && Warehouse.keyOf(first!.get("label")) != key && !inStack {
                let firstLabel: String = jStr(first!.get("label"))
                let why: String = try Py.truthy(need(first!, "forecast")) ? firstLabel + " is not ready yet"
                        : firstLabel + " comes first"
                let ownStep: String = try Values.str(need(unit, "step"))
                let nextStep: String = try Values.str(need(first!, "step"))
                var text = label + " is step " + ownStep + " of the plan, and the next step is "
                text += nextStep + ": " + why + ". Loading out "
                text += "of order can block positions further in. Load in order, replan with what is ready, or record where "
                text += "the pallet was actually put."
                throw Warehouse.WarehouseError(text)
            }
            let box = try pick(unit, "x", "y", "z", "l", "w", "h")
            let problems = try geometryProblems(project, truck, pallet, box)
            if !problems.isEmpty() {
                throw Warehouse.WarehouseError(problems.get(0) + " Replan before loading this pallet.")
            }
            let on = try need(unit, "on")
            if try Py.truthy(on) && !loaded.contains(Warehouse.keyOf(on)) {
                let onText: String = try Values.str(on)
                throw Warehouse.WarehouseError(label + " goes on top of " + onText + ", which is not loaded yet.")
            }
            let entry = Py.dict("truck_id", truck.get("id"))
            entry.putAll(box)
            entry.put("on", on)
            entry.put("seq", seq)
            entry.put("at", try Warehouse.now())
            entry.put("as_planned", true)
            pallet.put("loaded", entry)
            let stepText: String = try Values.str(unit.get("step"))
            try Warehouse.event(project, "loaded", label + " confirmed loaded as planned (step " + stepText + ").",
                    Py.dict("label", pallet.get("label")))
            return label + " is confirmed as loaded (step " + stepText + ")."
        }
        if v.get("height_cm") == nil {
            throw Warehouse.WarehouseError("The size of " + label + " is not known. Measure it first.")
        }
        let `where` = try Py.map(actual)
        var x = 0.0
        var y = 0.0
        do {
            x = try Values.toFloat(`where`.get("x_cm"))
            y = try Values.toFloat(`where`.get("y_cm"))
        } catch is Values.Refused {
            throw Warehouse.WarehouseError("Give the distance from the front wall and from the left wall.")
        }
        let rotated = Py.truthy(`where`.get("rotated"))
        let l = rotated ? v.get("width_cm") : v.get("length_cm")
        let w = rotated ? v.get("length_cm") : v.get("width_cm")
        var z: Any? = 0.0
        var on: Any? = nil
        if Py.truthy(`where`.get("on")) {
            let lower = try Warehouse.find(project, `where`.get("on"))
            let below: PyDict? = try Py.mapN(lower.get("loaded"))
            let lowerLabel: String = jStr(lower.get("label"))
            if lower === pallet || !Py.truthy(below) || !Py.eq(below!.get("truck_id"), truck.get("id")) {
                throw Warehouse.WarehouseError(lowerLabel + " is not recorded as loaded, so nothing can be recorded on top of it.")
            }
            for p in try Py.maps(project.get("pallets")) {
                if try Py.truthy(p.get("loaded"))
                        && Warehouse.keyOf(need(Py.map(p.get("loaded")), "on")) == Warehouse.keyOf(lower.get("label")) {
                    throw Warehouse.WarehouseError("Another pallet is already recorded on top of " + lowerLabel + ".")
                }
            }
            z = try Values.add(need(below!, "z"), need(below!, "h"))
            on = lower.get("label")
        }
        let box = Py.dict("x", x, "y", y, "z", z, "l", l, "w", w, "h", v.get("height_cm"))
        let problems = try geometryProblems(project, truck, pallet, box)
        if !problems.isEmpty() {
            throw Warehouse.WarehouseError(problems.get(0) + " Check the measurements: a pallet cannot be recorded there.")
        }
        let entry = Py.dict("truck_id", truck.get("id"))
        entry.putAll(box)
        entry.put("on", on)
        entry.put("seq", seq)
        entry.put("at", try Warehouse.now())
        entry.put("as_planned", false)
        pallet.put("loaded", entry)
        try Warehouse.event(project, "loaded_elsewhere", label + " recorded as loaded at a position other than planned.",
                Py.dict("label", pallet.get("label")))
        return label + " is recorded where it was actually put. Review the rest of the plan."
    }

    /**
     * Check a stored pallet plan again from its coordinates (a file may have been edited).
     * Returns false, and marks the plan invalid, when it no longer passes.
     */
    static func recheck(_ record: PyDict) throws -> Bool {
        let plan = try Py.map(need(record, "plan"))
        let fresh: PyDict
        do {
            fresh = try Planner.checkPlan(plan)
        } catch let e as JException where e is Planner.PlanError || e is Values.Refused || e is NoSuchElementException {
            plan.put("valid", false)
            return false
        }
        let loaded = PyList()
        for u in try Py.maps(need(record, "units")) {
            if Py.eq(u.get("kind"), "loaded") {
                loaded.add(try need(u, "step"))
            }
        }
        let validation = try Py.map(fresh.get("validation"))
        var faults = false
        for v in try Py.maps(validation.get("violations")) {
            var recorded = false
            for step in loaded {
                if Py.eq(step, v.get("step")) {
                    recorded = true
                    break
                }
            }
            if !recorded {
                faults = true
                break
            }
        }
        if faults && Py.truthy(plan.get("valid")) {
            plan.put("valid", false)
            plan.put("validation", validation)
            plan.put("warnings", fresh.get("warnings"))
            let statement = "This layout did NOT pass the independent checks and must not be used."
            let summary = try Py.map(need(plan, "summary"))
            summary.put("result_statement", statement)
            record.put("statement", statement)
            return false
        }
        return true
    }

    static let ACTIONS: JMap<String, Warehouse.Action> = actions()

    private static func actions() -> JMap<String, Warehouse.Action> {
        let m = JMap<String, Warehouse.Action>()
        m.put("load_decide", { project, a in try LoadPlan.aLoadDecide(project, a) })
        m.put("load_clear", { project, a in try LoadPlan.aLoadClear(project, a) })
        m.put("confirm_load", { project, a in try LoadPlan.aConfirmLoad(project, a) })
        return m
    }

    private static func metric(_ plans: PyList, _ key: String) throws -> Any {
        let values = PyList()
        for c in try Py.maps(plans) {
            values.add(try need(Py.map(need(c, "metrics")), key))
        }
        return try Values.sum(values)
    }

    /** The figures of the Results section, each marked as actual, proposed or forecast. */
    static func results(_ project: PyDict) throws -> PyDict {
        let t = try Warehouse.totals(project)
        let confirmed = PyList()
        let stillOpen = PyList()
        for c in try Py.maps(project.get("consolidations")) {
            let status = try need(c, "status")
            if Py.eq(status, "confirmed") {
                confirmed.add(c)
            }
            if Py.eq(status, "proposed") || Py.eq(status, "approved") {
                stillOpen.add(c)
            }
        }
        let record: PyDict? = try Py.mapN(Py.map(project.get("load")).get("plan"))
        let consolidation = PyDict()
        consolidation.put("proposed_plans", stillOpen.size())
        consolidation.put("proposed_pallets", try metric(stillOpen, "proposed_pallets"))
        consolidation.put("proposed_eliminated", try metric(stillOpen, "eliminated"))
        consolidation.put("confirmed_plans", confirmed.size())
        consolidation.put("confirmed_pallets", try metric(confirmed, "proposed_pallets"))
        consolidation.put("confirmed_eliminated", try metric(confirmed, "eliminated"))
        consolidation.put("boxes_to_transfer", try metric(stillOpen, "boxes_to_transfer"))
        consolidation.put("boxes_transferred", try metric(confirmed, "boxes_to_transfer"))
        consolidation.put("handling_minutes_estimate", try metric(stillOpen, "handling_minutes_estimate"))
        let out = PyDict()
        out.put("totals", t)
        out.put("consolidation", consolidation)
        out.put("plan", nil)
        out.put("accounting", objects(try Warehouse.account(project)))
        if Py.truthy(record) {
            let approved: PyDict = record!
            let loadedNow = JSet<String>()
            for p in try Py.maps(project.get("pallets")) {
                if Py.truthy(p.get("loaded")) {
                    loadedNow.add(try Warehouse.keyOf(p.get("label")))
                }
            }
            let m = try PyDict(Py.map(need(approved, "metrics")))
            var confirmedNow = 0
            var remaining = 0
            let unplaced = PyList()
            let units = try Py.list(need(approved, "units"))
            for u in try Py.maps(units) {
                let there = try loadedNow.contains(Warehouse.keyOf(need(u, "label")))
                confirmedNow += there ? 1 : 0
            }
            for u in try Py.maps(units) {
                if try Py.truthy(need(u, "placed")) && !Py.truthy(need(u, "forecast"))
                        && !loadedNow.contains(Warehouse.keyOf(u.get("label"))) {
                    remaining += 1
                }
            }
            m.put("confirmed_loaded_now", confirmedNow)
            m.put("remaining_to_load_now", remaining)
            let plan = try Py.map(need(approved, "plan"))
            let warnings = try Py.list(need(plan, "warnings"))
            for u in try Py.maps(units) {
                if try !Py.truthy(need(u, "placed")) {
                    unplaced.add(try Py.dict("label", u.get("label"), "reason_text", need(u, "reason_text"), "kind", need(u, "kind")))
                }
            }
            let shown = PyDict()
            shown.put("metrics", m)
            shown.put("valid", try need(plan, "valid"))
            shown.put("statement", try need(approved, "statement"))
            shown.put("version", approved.get("version"))
            shown.put("mode", try need(approved, "mode"))
            shown.put("reserve", try need(approved, "reserve"))
            shown.put("warnings", PyList(warnings.subList(0, Swift.min(50, warnings.size()))))
            shown.put("unplaced", unplaced)
            shown.put("excluded", try need(approved, "excluded"))
            shown.put("unverified", try need(approved, "unverified"))
            out.put("plan", shown)
        }
        return out
    }
}
