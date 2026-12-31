import Foundation

/**
 * Short messages that appear at the bottom of the window and leave on their own.
 * The state raises them here; the window shows them.
 */
public final class Toasts {

    /** How long a message stays when nothing else is said, in milliseconds. */
    public static let DURATION_MS: Int = 4000

    /**
     * One message.
     *
     * kind: `success`, `error`, `info`, `warning` or `message`
     * description: a second, quieter line, or null
     */
    public final class Toast {
        public let id: Int
        public let kind: String
        public let title: String
        public let description: String?
        public let durationMs: Int

        public init(_ id: Int, _ kind: String, _ title: String, _ description: String?, _ durationMs: Int) {
            self.id = id
            self.kind = kind
            self.title = title
            self.description = description
            self.durationMs = durationMs
        }
    }

    private let raised = JList<Toast>()
    private let listeners = JList<(Toast) -> Void>()
    private let dismissListeners = JList<(Int) -> Void>()
    private var nextId: Int = 1

    public init() {
    }

    @discardableResult
    public func success(_ title: String) -> Int {
        return show("success", title, nil, Toasts.DURATION_MS)
    }

    @discardableResult
    public func success(_ title: String, _ description: String?) -> Int {
        return show("success", title, description, Toasts.DURATION_MS)
    }

    @discardableResult
    public func error(_ title: String) -> Int {
        return show("error", title, nil, Toasts.DURATION_MS)
    }

    @discardableResult
    public func error(_ title: String, _ description: String?) -> Int {
        return show("error", title, description, Toasts.DURATION_MS)
    }

    @discardableResult
    public func info(_ title: String) -> Int {
        return show("info", title, nil, Toasts.DURATION_MS)
    }

    @discardableResult
    public func info(_ title: String, _ description: String?) -> Int {
        return show("info", title, description, Toasts.DURATION_MS)
    }

    @discardableResult
    public func warning(_ title: String) -> Int {
        return show("warning", title, nil, Toasts.DURATION_MS)
    }

    @discardableResult
    public func warning(_ title: String, _ description: String?) -> Int {
        return show("warning", title, description, Toasts.DURATION_MS)
    }

    @discardableResult
    public func message(_ title: String) -> Int {
        return show("message", title, nil, Toasts.DURATION_MS)
    }

    @discardableResult
    public func message(_ title: String, _ description: String?) -> Int {
        return show("message", title, description, Toasts.DURATION_MS)
    }

    /** Raise a message of any kind for a chosen time. Returns its id. */
    @discardableResult
    public func show(_ kind: String, _ title: String, _ description: String?, _ durationMs: Int) -> Int {
        let t = Toast(nextId, kind, title, description, durationMs)
        nextId += 1
        raised.add(t)
        for l in listeners.copy() {
            l(t)
        }
        return t.id
    }

    /** Take a message away before its time. */
    public func dismiss(_ id: Int) {
        for l in dismissListeners.copy() {
            l(id)
        }
    }

    /** Be told of every message raised from now on. */
    public func onToast(_ listener: @escaping (Toast) -> Void) {
        listeners.add(listener)
    }

    /** Be told when a message is taken away with `dismiss`. */
    public func onDismiss(_ listener: @escaping (Int) -> Void) {
        dismissListeners.add(listener)
    }

    /** Every message raised so far, oldest first. */
    public func history() -> JList<Toast> {
        return raised.copy()
    }

    /** Forget the messages raised so far (the ones on screen stay). */
    public func clearHistory() {
        raised.clear()
    }
}
