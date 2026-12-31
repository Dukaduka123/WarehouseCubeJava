import Foundation

/**
 * Where screens plug into the window. The window itself has the top bar, the row of
 * sections and the frame of the Truck section; what fills them is registered here.
 *
 * A section's screen is registered under the section's key ("freight", "pallets",
 * "consolidation", "planner", "loading", "results"). The Truck section is a frame of three
 * areas, registered under `TRUCK_LEFT`, `TRUCK_CENTER` and
 * `TRUCK_RIGHT`. A dialog is registered under the name the state opens it by
 * ("addTruck", "editTruck", "import", "freight").
 *
 * A screen is made anew every time it comes on screen and dropped when it leaves, so it
 * keeps nothing of its own between visits: what must last lives in the store. Where nothing
 * is registered the window shows nothing in that place.
 */
// PORT: a screen is a JavaFX `Node` and a dialog a `Modal` in Java; here they are values of any kind,
// which the module with the screens casts to its own.
public enum Sections {
    /** The panel at the left of the Truck section: the truck and the freight. */
    public static let TRUCK_LEFT: String = "truck.left"
    /** The middle of the Truck section: the truck in 3D and what goes with it. */
    public static let TRUCK_CENTER: String = "truck.center"
    /** The panel at the right of the Truck section: the results. */
    public static let TRUCK_RIGHT: String = "truck.right"

    private static let SCREENS = JMap<String, (Store?) -> Any?>()
    private static let DIALOGS = JMap<String, (Store?) -> Any?>()
    private static let lock = NSLock()
    private static var listener: (() -> Void)? = nil

    private static func locked<T>(_ f: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return f()
    }

    /** Register what a place shows, made from the store. */
    public static func register(_ key: String, _ screen: @escaping (Store?) -> Any?) {
        locked {
            _ = SCREENS.put(key, screen)
        }
        changed()
    }

    /**
     * Register a dialog under the name the state opens it by. The window makes it and opens
     * it when `store.openDialog(name)` is called and closes it when the state names
     * another dialog or none.
     */
    public static func registerDialog(_ name: String, _ dialog: @escaping (Store?) -> Any?) {
        locked {
            _ = DIALOGS.put(name, dialog)
        }
        changed()
    }

    public static func isRegistered(_ key: String) -> Bool {
        return locked { SCREENS.containsKey(key) }
    }

    public static func isDialogRegistered(_ name: String) -> Bool {
        return locked { DIALOGS.containsKey(name) }
    }

    /** Take a registration away (tests). */
    public static func unregister(_ key: String) {
        locked {
            _ = SCREENS.remove(key)
            _ = DIALOGS.remove(key)
        }
        changed()
    }

    /** Make the screen of a place, or null when nothing is registered for it. */
    public static func create(_ key: String, _ store: Store?) -> Any? {
        guard let f = locked({ SCREENS.get(key) }) else {
            return nil
        }
        return f(store)
    }

    /** Make a dialog, or null when none is registered under the name. */
    public static func createDialog(_ name: String, _ store: Store?) -> Any? {
        guard let f = locked({ DIALOGS.get(name) }) else {
            return nil
        }
        return f(store)
    }

    /** The window asks to be told when a registration changes while it is open. */
    public static func onChange(_ told: (() -> Void)?) {
        listener = told
    }

    private static func changed() {
        guard let r = listener else {
            return
        }
        if Thread.isMainThread {
            r()
        } else {
            DispatchQueue.main.async(execute: r)
        }
    }
}
