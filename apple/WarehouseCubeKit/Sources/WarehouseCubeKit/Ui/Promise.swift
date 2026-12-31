import Foundation

/** A promise of any kind of value: what `Promise.all` waits for (Java's `Promise<?>`). */
public protocol AnyPromise: AnyObject {
    /** Be told when it is settled: with the failure, or nil when there was none. */
    func onSettled(_ f: @escaping (Error?) -> Void)
}

/**
 * The outcome of something that finishes later: a value, or a failure.
 *
 * Listeners always run on the interface thread, and never inside the call that registers
 * them or the call that settles the promise: they run right after the code that is running
 * now has returned. So state read before `then` is still the state when `then`
 * returns, and code written as a chain reads in the order it runs.
 *
 *     store.saveProject(false).then { saved in if saved { close() } }
 *     api.checkTruck(truck)
 *        .then { r in try Docs.maps(r, "problems") }
 *        .rescue { e in JList<PyDict>() }
 */
// PORT: a value that may be null in Java is a promise of an optional: `Promise<FileRef?>`. The
// handlers here catch whatever is thrown, as Java's catch every `Throwable`: it becomes the failure.
public final class Promise<T>: AnyPromise {
    private let home: Loop
    private var handled: Bool = false
    private var outcome: Result<T, Error>? = nil
    private var waiting: [() -> Void] = []

    /** A promise that its maker settles with `resolve` or `reject`. */
    public init(_ loop: Loop) {
        home = loop
    }

    public static func resolved(_ loop: Loop, _ value: T) -> Promise<T> {
        let p = Promise<T>(loop)
        p.settle(.success(value))
        return p
    }

    public static func rejected(_ loop: Loop, _ error: Error) -> Promise<T> {
        let p = Promise<T>(loop)
        p.settle(.failure(error))
        return p
    }

    /** Settles with a value. The first settlement counts; later ones are ignored. Callable from any thread. */
    public func resolve(_ v: T) {
        if home.isUiThread() {
            settle(.success(v))
        } else {
            home.post { self.settle(.success(v)) }
        }
    }

    /** Settles with a failure. The first settlement counts; later ones are ignored. Callable from any thread. */
    public func reject(_ e: Error) {
        if home.isUiThread() {
            settle(.failure(e))
        } else {
            home.post { self.settle(.failure(e)) }
        }
    }

    private func settle(_ r: Result<T, Error>) {
        if outcome != nil {
            return
        }
        outcome = r
        let run: [() -> Void] = waiting
        waiting = []
        for job in run {
            home.micro(job)
        }
        if case .failure(let e) = r, run.isEmpty {
            // a failure nobody listens to is a programming error worth seeing, unless a listener arrives in time
            home.micro {
                if !self.handled && !(e is ApiError) {
                    uiReport(e)
                }
            }
        }
    }

    /** Calls back with the outcome, once there is one. */
    private func listen(_ f: @escaping (Result<T, Error>) -> Void) {
        handled = true
        let job: () -> Void = {
            if let r = self.outcome {
                f(r)
            }
        }
        if outcome != nil {
            home.micro(job)
        } else {
            waiting.append(job)
        }
    }

    public func onSettled(_ f: @escaping (Error?) -> Void) {
        listen { r in
            if case .failure(let e) = r {
                f(e)
            } else {
                f(nil)
            }
        }
    }

    public func isSettled() -> Bool {
        return outcome != nil
    }

    /** The value, when the promise was settled with one; null before that and after a failure. */
    public func value() -> T? {
        if let r = outcome, case .success(let v) = r {
            return v
        }
        return nil
    }

    /** The failure, when the promise was settled with one. */
    public func error() -> Error? {
        if let r = outcome, case .failure(let e) = r {
            return e
        }
        return nil
    }

    /** The loop this promise calls its listeners on. */
    public func loop() -> Loop {
        return home
    }

    /** What to make of the value. A failure passes through; an error thrown by `f` becomes the failure. */
    @discardableResult
    public func then<R>(_ f: @escaping (T) throws -> R) -> Promise<R> {
        let out = Promise<R>(home)
        listen { r in
            switch r {
            case .failure(let e):
                out.settle(.failure(e))
            case .success(let v):
                do {
                    out.settle(.success(try f(v)))
                } catch {
                    out.settle(.failure(error))
                }
            }
        }
        return out
    }

    /** Like `then` for a step that itself finishes later. */
    @discardableResult
    public func thenAsync<R>(_ f: @escaping (T) throws -> Promise<R>) -> Promise<R> {
        let out = Promise<R>(home)
        listen { r in
            switch r {
            case .failure(let e):
                out.settle(.failure(e))
            case .success(let v):
                do {
                    let inner: Promise<R> = try f(v)
                    inner.listen { x in out.settle(x) }
                } catch {
                    out.settle(.failure(error))
                }
            }
        }
        return out
    }

    /** Run something with the value and pass nothing on. */
    @discardableResult
    public func thenRun(_ f: @escaping (T) throws -> Void) -> Promise<Void> {
        return then(f)
    }

    /** What to give instead when there was a failure. A value passes through. */
    @discardableResult
    public func rescue(_ f: @escaping (Error) throws -> T) -> Promise<T> {
        let out = Promise<T>(home)
        listen { r in
            switch r {
            case .success:
                out.settle(r)
            case .failure(let e):
                do {
                    out.settle(.success(try f(e)))
                } catch {
                    out.settle(.failure(error))
                }
            }
        }
        return out
    }

    /** Like `rescue` for a replacement that itself finishes later. */
    @discardableResult
    public func rescueAsync(_ f: @escaping (Error) throws -> Promise<T>) -> Promise<T> {
        let out = Promise<T>(home)
        listen { r in
            switch r {
            case .success:
                out.settle(r)
            case .failure(let e):
                do {
                    let inner: Promise<T> = try f(e)
                    inner.listen { x in out.settle(x) }
                } catch {
                    out.settle(.failure(error))
                }
            }
        }
        return out
    }

    /** Something to run in either case. The outcome passes through, unless `job` throws. */
    @discardableResult
    public func finallyDo(_ job: @escaping () throws -> Void) -> Promise<T> {
        let out = Promise<T>(home)
        listen { r in
            do {
                try job()
            } catch {
                out.settle(.failure(error))
                return
            }
            out.settle(r)
        }
        return out
    }
}

extension Promise where T == Void {
    /** Settled when every one of the promises is; fails with the first failure. */
    public static func all(_ loop: Loop, _ promises: JList<AnyPromise>) -> Promise<Void> {
        let out = Promise<Void>(loop)
        if promises.isEmpty() {
            out.resolve(())
            return out
        }
        var left: Int = promises.size()
        for p in promises {
            p.onSettled { e in
                if let failure = e {
                    out.reject(failure)
                    return
                }
                left -= 1
                if left == 0 {
                    out.resolve(())
                }
            }
        }
        return out
    }
}
