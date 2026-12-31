import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * A loop for tests: everything runs on the test's own thread, and time moves only when the
 * test says so. Backend work waits in a queue; by default it is done as soon as the loop
 * runs, or one piece at a time when `hold` is set.
 */
final class TestLoop: Loop {
    private final class Timed {
        let at: Int
        let seq: Int
        let task: () throws -> Void
        var cancelled: Bool = false

        init(_ at: Int, _ seq: Int, _ task: @escaping () throws -> Void) {
            self.at = at
            self.seq = seq
            self.task = task
        }
    }

    private var tasks: [() throws -> Void] = []
    private var jobs: [() throws -> Void] = []
    private var work: [() -> Void] = []
    private var timers: [Timed] = []
    private var clock: Int = 0
    private var seq: Int = 0
    /** Keep backend work waiting until `runWork` is called. */
    var hold: Bool = false

    init() {
    }

    /** What a task throws comes out of `run` in Java; here it fails the test. */
    private func runOne(_ task: () throws -> Void) {
        do {
            try task()
        } catch {
            XCTFail("a task threw: " + String(describing: error))
        }
    }

    func post(_ task: @escaping () throws -> Void) {
        tasks.append(task)
    }

    @discardableResult
    func later(_ millis: Int, _ task: @escaping () throws -> Void) -> LoopCancel {
        let timer = Timed(clock + millis, seq, task)
        seq += 1
        timers.append(timer)
        return LoopCancel {
            timer.cancelled = true
        }
    }

    func micro(_ job: @escaping () throws -> Void) {
        jobs.append(job)
    }

    func background(_ w: @escaping () -> Void) {
        work.append(w)
    }

    func frames(_ n: Int, _ task: @escaping () throws -> Void) {
        tasks.append(task)
    }

    func isUiThread() -> Bool {
        return true
    }

    func now() -> Int {
        return clock
    }

    /** Backend work that is waiting. */
    func waitingWork() -> Int {
        return work.count
    }

    private func drain() {
        while !jobs.isEmpty {
            let job: () throws -> Void = jobs.removeFirst()
            runOne(job)
        }
    }

    /** Run everything that can run without time passing. */
    func run() {
        while true {
            drain()
            if !tasks.isEmpty {
                let task: () throws -> Void = tasks.removeFirst()
                runOne(task)
                continue
            }
            if !hold && !work.isEmpty {
                let w: () -> Void = work.removeFirst()
                w()
                continue
            }
            return
        }
    }

    /** Do the next piece of backend work that is waiting, and what follows from it. */
    func runWork() {
        run()
        if !work.isEmpty {
            let w: () -> Void = work.removeFirst()
            w()
        }
        run()
    }

    /** Let time pass: timers fire in order, and everything they lead to runs. */
    func advance(_ millis: Int) {
        let until: Int = clock + millis
        run()
        while true {
            var next: Timed? = nil
            for t in timers where t.at <= until {
                guard let n = next else {
                    next = t
                    continue
                }
                if t.at < n.at || (t.at == n.at && t.seq < n.seq) {
                    next = t
                }
            }
            guard let timer = next else {
                break
            }
            timers.removeAll { $0 === timer }
            clock = Swift.max(clock, timer.at)
            if !timer.cancelled {
                runOne(timer.task)
                run()
            }
        }
        clock = until
    }
}
