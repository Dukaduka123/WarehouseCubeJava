import Foundation

/**
 * Boxes put by hand on a pallet that is already on the trailer. Only in the Swift app: the desktop asks
 * to record the unloading first. The pallet stays recorded as loaded, where it stands; what was measured
 * before no longer describes it, and the approved plan is then said to need another look (`LoadPlan.review`).
 */
public enum HandAdd {
    /** `label`, `line_id`, `count`, and `from`: the pallet they come from; without it they are on none. */
    static func aHandAdd(_ project: PyDict, _ a: PyDict) throws -> String {
        let pallet = try Warehouse.find(project, a.get("label"))
        let was: Any? = pallet.get("loaded")
        let measured: Bool = Py.truthy(pallet.get("measured"))
        // the same bookkeeping as for a pallet on the dock; a refusal throws the whole copy of the project away
        pallet.put("loaded", nil)
        var message: String
        if Py.truthy(a.get("from")) {
            message = try Warehouse.aPalletTransfer(project, Py.dict("from", a.get("from"), "to", a.get("label"),
                    "line_id", a.get("line_id"), "count", a.get("count")))
        } else {
            message = try Warehouse.aPalletAssign(project, a)
        }
        pallet.put("loaded", was)
        if !Py.truthy(was) {
            return message
        }
        pallet.put("measured", nil)
        let key: String = try Warehouse.keyOf(pallet.get("label"))
        try Palletize.refresh(project, JSet<String>.of(key))
        let view: PyDict = try Warehouse.view(project, pallet)
        try raise(project, pallet, key, view.get("height_cm"))
        try outdate(project, pallet, key)
        try Warehouse.event(project, "hand_added", message + " By hand, on the trailer.", Py.dict("label", pallet.get("label")))
        message += " It stays recorded as loaded. Plan the rest of the load again."
        if Py.eq(view.get("fits"), false) {
            message += " Check the pallet: by estimate these boxes do not fit on it below its maximum height, "
            message += "and the plan still counts the height it had before."
        }
        if measured {
            message += " Its measured size and weight no longer count: measure it again."
        }
        return message
    }

    /** The height recorded on the trailer grows with the pallet, unless another one stands on it. */
    private static func raise(_ project: PyDict, _ pallet: PyDict, _ key: String, _ now: Any?) throws {
        for p in try Py.maps(project.get("pallets")) {
            if Py.truthy(p.get("loaded")) {
                let on: Any? = try Py.map(p.get("loaded")).get("on")
                if try Py.truthy(on) && Warehouse.keyOf(on) == key {
                    return
                }
            }
        }
        let record = try Py.map(pallet.get("loaded"))
        if try now != nil && Py.f(now) > Py.f(record.get("h")) {
            record.put("h", try Py.f(now))
        }
    }

    /**
     * `LoadPlan.review` takes a pallet loaded since the approval as the one that was planned: nothing else
     * changes a loaded pallet. What the plan remembers of this one is therefore written as of a loaded pallet
     * with another weight, so that the review finds the difference, here and on the desktop. A new plan
     * remembers the pallet as it is then.
     */
    private static func outdate(_ project: PyDict, _ pallet: PyDict, _ key: String) throws {
        let load = try Py.map(project.get("load"))
        guard Py.truthy(load.get("plan")) else {
            return
        }
        let plan = try PyDict(Py.map(load.get("plan")))
        guard Py.truthy(plan.get("snapshot")) else {
            return
        }
        let snapshot = try PyDict(Py.map(plan.get("snapshot")))
        for e in snapshot.entrySet() {
            if try Warehouse.keyOf(e.key) == key {
                let at = try Py.map(pallet.get("loaded"))
                let one = try PyDict(Py.map(e.value))
                one.put("kind", "loaded")
                one.put("pos", try Py.listOf(Values.round(at.get("x"), 2), Values.round(at.get("y"), 2), Values.round(at.get("z"), 2)))
                one.put("gross_kg", -1.0)
                snapshot.put(e.key, one)
                break
            }
        }
        plan.put("snapshot", snapshot)
        load.put("plan", plan)
    }

    public static let ACTIONS: JMap<String, Warehouse.Action> = {
        let m = JMap<String, Warehouse.Action>()
        m.put("pallet_hand_add", { p, a in try HandAdd.aHandAdd(p, a) })
        return m
    }()
}
