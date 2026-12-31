import Foundation

/**
 * Plays the loading sequence: while the state says "playing", one more unit is shown per
 * tick, and playing stops at the last one. The time between two ticks follows the speed.
 */
public final class Playback {
    private let store: Store
    private var timer: LoopCancel? = nil
    private var playing: Bool = false
    private var speed: Double = 0
    private var count: Int = 0
    private var started: Bool = false

    public init(_ store: Store) {
        self.store = store
    }

    /** Milliseconds between two units at a speed (1 is one unit in 0.9 seconds; never faster than 25 a second). */
    public static func interval(_ speed: Double) -> Int {
        return jRound(jMax(40, 900 / speed))
    }

    /** The number of units of the plan on screen. */
    public static func units(_ s: AppState) throws -> Int {
        let active: PyDict? = try Store.activePlan(s)
        guard let plan = active else {
            return 0
        }
        return try Docs.list(plan, "placements").size()
    }

    /** Begin to follow the state. */
    public func start() throws {
        started = true
        try sync()
    }

    /** Stop following the state; a running timer is dropped. */
    public func stop() {
        started = false
        cancel()
        playing = false
    }

    /** Tell the player that the state changed: the timer is started anew when playing, the speed or the number of units changed. */
    public func sync() throws {
        if !started {
            return
        }
        let s: AppState = try store.get()
        let n: Int = try Playback.units(s)
        if s.playing == playing && s.speed == speed && n == count {
            return
        }
        playing = s.playing
        speed = s.speed
        count = n
        cancel()
        if playing && n > 0 {
            try schedule()
        }
    }

    private func schedule() throws {
        let loop: Loop = try store.loop()
        timer = loop.later(Playback.interval(speed)) { [weak self] in
            guard let me = self else {
                return
            }
            me.timer = nil
            try me.tick()
            if me.started && me.playing && me.count > 0 && me.timer == nil {
                try me.schedule()
            }
        }
    }

    private func cancel() {
        if let running = timer {
            running.cancel()
            timer = nil
        }
    }

    /** One step of the sequence: the next unit, or the end of playing after the last. */
    func tick() throws {
        let s: AppState = try store.get()
        let n: Int = count
        let at: Int = s.upTo ?? n
        if at >= n {
            try store.setPlaying(false)
        } else {
            try store.setUpTo(at + 1)
        }
        try sync()
    }
}
