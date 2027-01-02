import Foundation

/**
 * Boxes put by hand on a pallet that is already on the trailer. Only in the Swift app: the desktop asks
 * to record the unloading first. The pallet stays recorded as loaded, where it stands; what was measured
 * before no longer describes it, and the plan is then said to need another look (`LoadPlan.review`).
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

    public static let ACTIONS: JMap<String, Warehouse.Action> = {
        let m = JMap<String, Warehouse.Action>()
        m.put("pallet_hand_add", { p, a in try HandAdd.aHandAdd(p, a) })
        return m
    }()
}
