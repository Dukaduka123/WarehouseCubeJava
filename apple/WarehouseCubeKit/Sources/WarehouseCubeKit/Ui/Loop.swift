import Foundation

/** Something that was scheduled and can still be called off: Java's `Loop.Cancel`. */
public final class LoopCancel {
    private let action: () -> Void

    public init(_ action: @escaping () -> Void) {
        self.action = action
    }

    public func cancel() {
        action()
    }
}

/**
 * Where the interface's work runs: one interface thread on which every piece of state is read
 * and written, and one background worker that makes the backend calls in the order asked.
 *
 * The application uses `MainLoop`. Tests use a loop with a clock they move by hand.
 */
// PORT: a task may throw, as a Java `Runnable` may; what it throws is written to the error output.
public protocol Loop: AnyObject {

    /** Run a task on the interface thread, after what is already waiting there. Callable from any thread. */
    func post(_ task: @escaping () throws -> Void)

    /** Run a task on the interface thread after a delay in milliseconds. Interface thread only. */
    @discardableResult
    func later(_ millis: Int, _ task: @escaping () throws -> Void) -> LoopCancel

    /**
     * Run a short job as soon as the code that is running now has returned, before anything
     * scheduled with `post` or `later`. Interface thread only. Promises use it
     * to call their listeners.
     */
    func micro(_ job: @escaping () throws -> Void)

    /** Run work off the interface thread. Work is done one piece at a time, in the order given. */
    func background(_ work: @escaping () -> Void)

    /** Run a task once the window has been drawn `n` more times. Interface thread only. */
    func frames(_ n: Int, _ task: @escaping () throws -> Void)

    /** Is the caller on the interface thread? */
    func isUiThread() -> Bool
}

/** Writes an error that nobody handles to the error output: Java's `printStackTrace()`. */
func uiReport(_ e: Error) {
    FileHandle.standardError.write(Data(jUtf8("Not handled: " + String(describing: e) + "\n")))
}
