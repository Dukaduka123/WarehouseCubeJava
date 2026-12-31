import Foundation

/**
 * The loop of the running application: the main thread is the interface thread, and one
 * queue makes the backend calls in order. (Java's `FxLoop`.)
 */
public final class MainLoop: Loop {
    private let worker = DispatchQueue(label: "backend-calls", qos: .userInitiated)
    private var jobs: [() throws -> Void] = []
    private var inTask: Bool = false
    private var drainScheduled: Bool = false
    /** Guards `stopped`, which the worker reads. */
    private let lock = NSLock()
    private var stopped: Bool = false

    public init() {
    }

    // PORT: Java's handlers here catch everything, errors too: whatever comes out of a task ends there.
    private func runOne(_ task: () throws -> Void) {
        do {
            try task()
        } catch {
            uiReport(error)
        }
    }

    private func runTask(_ task: () throws -> Void) {
        let outer: Bool = inTask
        inTask = true
        runOne(task)
        if !outer {
            drain()
            inTask = false
        }
    }

    private func drain() {
        while !jobs.isEmpty {
            // a job may add others: they run in this same round, after those that wait already
            let job: () throws -> Void = jobs.removeFirst()
            runOne(job)
        }
    }

    public func post(_ task: @escaping () throws -> Void) {
        DispatchQueue.main.async {
            self.runTask(task)
        }
    }

    @discardableResult
    public func later(_ millis: Int, _ task: @escaping () throws -> Void) -> LoopCancel {
        let timer = DispatchWorkItem {
            self.runTask(task)
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(Swift.max(1, millis)), execute: timer)
        return LoopCancel {
            timer.cancel()
        }
    }

    public func micro(_ job: @escaping () throws -> Void) {
        jobs.append(job)
        if !inTask && !drainScheduled {
            // called from an event handler of the window: run when that handler has returned
            drainScheduled = true
            DispatchQueue.main.async {
                self.drainScheduled = false
                self.runTask {
                }
            }
        }
    }

    public func background(_ work: @escaping () -> Void) {
        worker.async {
            if !self.isStopped() {
                work()
            }
        }
    }

    /** `n` pictures of a screen that is drawn 60 times a second. */
    public func frames(_ n: Int, _ task: @escaping () throws -> Void) {
        if n <= 0 {
            runTask(task)
            return
        }
        later((n * 1000 + 59) / 60, task)
    }

    public func isUiThread() -> Bool {
        return Thread.isMainThread
    }

    private func isStopped() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return stopped
    }

    /** Stop the worker. Calls that were not started yet are dropped. */
    public func shutdown() {
        lock.lock()
        defer { lock.unlock() }
        stopped = true
    }
}
