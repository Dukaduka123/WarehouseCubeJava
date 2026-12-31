import Foundation

/**
 * Undo and redo for manual adjustment. The history lives in the interface only.
 *
 * past: the earlier states, oldest first
 * present: the state on screen
 * future: the states that were undone, the next one to redo first
 */
public final class History<T> {
    /** The most steps that can be undone. */
    // PORT: a class for any type has no constants of its own in Swift: it is asked for as `History<X>.MAX_HISTORY`.
    public static var MAX_HISTORY: Int {
        return 100
    }

    public let past: JList<T>
    public let present: T
    public let future: JList<T>

    public init(_ past: JList<T>, _ present: T, _ future: JList<T>) {
        self.past = past
        self.present = present
        self.future = future
    }

    public static func startHistory(_ present: T) -> History<T> {
        return History<T>(JList<T>(), present, JList<T>())
    }

    /** A new state: the present one joins the past (bounded), and nothing is left to redo. */
    public static func commit(_ h: History<T>, _ next: T) -> History<T> {
        var past: JList<T> = h.past.copy()
        past.add(h.present)
        if past.size() > MAX_HISTORY {
            past = past.subList(past.size() - MAX_HISTORY, past.size())
        }
        return History<T>(past, next, JList<T>())
    }

    /** One step back. The same history when there is nothing to undo. */
    public static func undo(_ h: History<T>) -> History<T> {
        if h.past.isEmpty() {
            return h
        }
        let future = JList<T>()
        future.add(h.present)
        future.addAll(h.future)
        let last: Int = h.past.size() - 1
        return History<T>(h.past.subList(0, last), h.past.get(last), future)
    }

    /** One step forward again. The same history when there is nothing to redo. */
    public static func redo(_ h: History<T>) -> History<T> {
        if h.future.isEmpty() {
            return h
        }
        let past: JList<T> = h.past.copy()
        past.add(h.present)
        return History<T>(past, h.future.get(0), h.future.subList(1, h.future.size()))
    }

    public static func canUndo(_ h: History<T>?) -> Bool {
        guard let x = h else {
            return false
        }
        return !x.past.isEmpty()
    }

    public static func canRedo(_ h: History<T>?) -> Bool {
        guard let x = h else {
            return false
        }
        return !x.future.isEmpty()
    }
}
