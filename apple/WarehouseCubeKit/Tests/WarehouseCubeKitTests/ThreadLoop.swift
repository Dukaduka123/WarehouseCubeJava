import Foundation
@testable import WarehouseCubeKit

/**
 * A loop with threads of its own and no window: one queue is the interface thread, one makes the
 * backend calls in order, as in the running application (`MainLoop`). For tests in which other
 * threads talk to the store.
 */
final class ThreadLoop: Loop {
    private let ui = DispatchQueue(label: "test-interface")
    private let worker = DispatchQueue(label: "test-backend-calls")
    private let mark = DispatchSpecificKey<Bool>()
    private let lock = NSLock()
    private var closed: Bool = false
    /** Used on the interface queue only. */
    private var jobs: [() throws -> Void] = []

    init() {
        ui.setSpecific(key: mark, value: true)
    }

    private func isClosed() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return closed
    }

    private func runOne(_ task: () throws -> Void) {
        do {
            try task()
        } catch {
            uiReport(error)
        }
    }

    private func runTask(_ task: () throws -> Void) {
        if isClosed() {
            return
        }
        runOne(task)
        while !jobs.isEmpty {
            let job: () throws -> Void = jobs.removeFirst()
            runOne(job)
        }
    }

    func post(_ task: @escaping () throws -> Void) {
        ui.async {
            self.runTask(task)
        }
    }

    @discardableResult
    func later(_ millis: Int, _ task: @escaping () throws -> Void) -> LoopCancel {
        let timer = DispatchWorkItem {
            self.runTask(task)
        }
        ui.asyncAfter(deadline: .now() + .milliseconds(Swift.max(1, millis)), execute: timer)
        return LoopCancel {
            timer.cancel()
        }
    }

    func micro(_ job: @escaping () throws -> Void) {
        jobs.append(job)
    }

    func background(_ work: @escaping () -> Void) {
        worker.async {
            if !self.isClosed() {
                work()
            }
        }
    }

    func frames(_ n: Int, _ task: @escaping () throws -> Void) {
        post(task)
    }

    func isUiThread() -> Bool {
        return DispatchQueue.getSpecific(key: mark) == true
    }

    /** Run something on the interface thread and wait for what it gives. */
    func on<T>(_ work: @escaping () throws -> T) throws -> T {
        if isUiThread() {
            return try work()
        }
        var given: Result<T, Error>? = nil
        let ready = DispatchSemaphore(value: 0)
        post {
            given = Result<T, Error> { try work() }
            ready.signal()
        }
        if ready.wait(timeout: .now() + .seconds(120)) == .timedOut {
            throw IllegalStateException("the interface thread did not answer")
        }
        return try jNeed(given).get()
    }

    /** Run something on the interface thread and wait until it has run. */
    func run(_ work: @escaping () throws -> Void) throws {
        try on(work)
    }

    /** Wait until a condition, looked at on the interface thread, holds; false when it did not within the time. */
    func until(_ condition: @escaping () throws -> Bool, _ millis: Int) throws -> Bool {
        let end = Date().addingTimeInterval(Double(millis) / 1000)
        while Date() < end {
            if try on(condition) {
                return true
            }
            Thread.sleep(forTimeInterval: 0.02)
        }
        return false
    }

    func close() {
        lock.lock()
        defer { lock.unlock() }
        closed = true
    }
}
