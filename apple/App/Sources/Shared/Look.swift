#if DEBUG
import Foundation
import WarehouseCubeKit

/// Only in builds for trying the app out: what it shows at the start is said from outside, so that a
/// simulator can go through the screens without a hand. See .github/workflows/apple-look.yml.
enum Look {
    /// The part of the Truck section shown on a narrow screen: "view" or "results".
    static var part: TruckPart {
        switch value("PART") {
        case "view": return .view
        case "results": return .results
        default: return .setup
        }
    }

    static func value(_ name: String) -> String? {
        let v = ProcessInfo.processInfo.environment["WC_" + name]
        return v == nil || v == "" ? nil : v
    }

    private static var stop: (() -> Void)?
    /// A view made twice must not press its buttons twice.
    static var boxesDone = false

    /// Writes how long the figures of the pallets take to arrive after a project was opened.
    private static func time(_ store: Store) {
        let from = Date()
        stop = store.subscribe { now, _ in
            if now.wh != nil {
                let review: Bool = Vals.truthy(calmly { try Docs.map(now.wh, "review") }, "needs_review")
                FileHandle.standardError.write(Data("pallet figures after \(Date().timeIntervalSince(from)) s, needs review: \(review)\n".utf8))
                stop?()
                stop = nil
            }
        }
    }

    static func begin(_ store: Store, _ started: Promise<Void>) {
        started.thenAsync { (_: Void) throws -> Promise<Void> in
            #if os(iOS)
            if value("SAMPLE") != nil {
                return TestLoads.open(store)
            }
            #endif
            guard let path = value("OPEN") else {
                return Promise<Void>.resolved(store.loop(), ())
            }
            return store.openProject(path)
        }.thenRun { (_: Void) throws -> Void in
            if value("TIME") != nil {
                time(store)
            }
            if let theme = value("THEME") {
                store.setTheme(theme)
            }
            if let section = value("SECTION") {
                store.setSection(section)
            }
            if let label = value("PALLET") {
                store.selectPallet(label)
            }
            if value("NEWPALLET") != nil {
                store.whAct(try PalletsLogic.createAction("")).thenRun { _ in
                    store.selectPallet(calmly { try PalletsLogic.createdLabel(Docs.list(store.get().project, "pallets")) })
                }
            }
            if value("LOADFIRST") != nil {
                let plan: PyDict? = try Docs.map(Docs.map(store.get().project, "load"), "plan")
                let units: JList<PyDict> = try Docs.maps(plan, "units")
                if let first = units.a.first(where: { Docs.integer($0, "step", 0) == 1 }), let label = Docs.str(first, "label") {
                    store.whAct(Docs.of("type", "confirm_load", "label", label)).thenRun { _ in store.selectPallet(label) }
                }
            }
            if let mode = value("MODE") {
                store.setMode(mode)
            }
            if let step = value("STEP").flatMap({ Int($0) }) {
                store.setUpTo(step)
            }
            if value("OPTIMIZE") != nil {
                store.optimize()
            }
            if value("PLAN") != nil {
                // as by hand: the screen is there before the button is pressed
                DispatchQueue.main.asyncAfter(deadline: .now() + .seconds(3)) { PlannerDoing.plan(store) }
            }
            if let dialog = value("DIALOG") {
                store.openDialog(dialog)
            }
            if let file = value("FILE") {
                store.takeFile(FileRef.of(file))
            }
        }
    }
}
#endif
