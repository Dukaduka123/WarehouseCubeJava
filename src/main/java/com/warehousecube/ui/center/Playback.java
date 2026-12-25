package com.warehousecube.ui.center;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Loop;
import com.warehousecube.ui.state.Store;
import java.util.Map;

/**
 * Plays the loading sequence: while the state says "playing", one more unit is shown per
 * tick, and playing stops at the last one. The time between two ticks follows the speed.
 */
public final class Playback {
    private final Store store;
    private Loop.Cancel timer;
    private boolean playing;
    private double speed;
    private int count;
    private boolean started;

    public Playback(Store store) {
        this.store = store;
    }

    /** Milliseconds between two units at a speed (1 is one unit in 0.9 seconds; never faster than 25 a second). */
    public static long interval(double speed) {
        return Math.round(Math.max(40, 900 / speed));
    }

    /** The number of units of the plan on screen. */
    static int units(AppState s) {
        Map<String, Object> plan = Store.activePlan(s);
        return plan == null ? 0 : Docs.list(plan, "placements").size();
    }

    /** Begin to follow the state. */
    public void start() {
        started = true;
        sync();
    }

    /** Stop following the state; a running timer is dropped. */
    public void stop() {
        started = false;
        cancel();
        playing = false;
    }

    /** Tell the player that the state changed: the timer is started anew when playing, the speed or the number of units changed. */
    public void sync() {
        if (!started) {
            return;
        }
        AppState s = store.get();
        int n = units(s);
        if (s.playing() == playing && s.speed() == speed && n == count) {
            return;
        }
        playing = s.playing();
        speed = s.speed();
        count = n;
        cancel();
        if (playing && n > 0) {
            schedule();
        }
    }

    private void schedule() {
        timer = store.loop().later(interval(speed), () -> {
            timer = null;
            tick();
            if (started && playing && count > 0 && timer == null) {
                schedule();
            }
        });
    }

    private void cancel() {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
    }

    /** One step of the sequence: the next unit, or the end of playing after the last. */
    void tick() {
        AppState s = store.get();
        int n = count;
        int at = s.upTo() == null ? n : s.upTo();
        if (at >= n) {
            store.setPlaying(false);
        } else {
            store.setUpTo(at + 1);
        }
        sync();
    }
}
