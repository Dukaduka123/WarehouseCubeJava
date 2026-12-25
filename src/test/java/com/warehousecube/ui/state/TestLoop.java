package com.warehousecube.ui.state;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * A loop for tests: everything runs on the test's own thread, and time moves only when the
 * test says so. Backend work waits in a queue; by default it is done as soon as the loop
 * runs, or one piece at a time when {@link #hold} is set.
 */
public final class TestLoop implements Loop {
    private record Timed(long at, long seq, Runnable task, boolean[] cancelled) {
    }

    private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    private final ArrayDeque<Runnable> micro = new ArrayDeque<>();
    private final ArrayDeque<Runnable> work = new ArrayDeque<>();
    private final List<Timed> timers = new ArrayList<>();
    private long now;
    private long seq;
    /** Keep backend work waiting until {@link #runWork} is called. */
    public boolean hold;

    @Override
    public void post(Runnable task) {
        tasks.add(task);
    }

    @Override
    public Cancel later(long millis, Runnable task) {
        boolean[] cancelled = {false};
        timers.add(new Timed(now + millis, seq++, task, cancelled));
        return () -> cancelled[0] = true;
    }

    @Override
    public void micro(Runnable job) {
        micro.add(job);
    }

    @Override
    public void background(Runnable w) {
        work.add(w);
    }

    @Override
    public void frames(int n, Runnable task) {
        tasks.add(task);
    }

    @Override
    public boolean isUiThread() {
        return true;
    }

    public long now() {
        return now;
    }

    /** Backend work that is waiting. */
    public int waitingWork() {
        return work.size();
    }

    private void drain() {
        Runnable job;
        while ((job = micro.poll()) != null) {
            job.run();
        }
    }

    /** Run everything that can run without time passing. */
    public void run() {
        while (true) {
            drain();
            Runnable task = tasks.poll();
            if (task != null) {
                task.run();
                continue;
            }
            if (!hold && !work.isEmpty()) {
                work.poll().run();
                continue;
            }
            return;
        }
    }

    /** Do the next piece of backend work that is waiting, and what follows from it. */
    public void runWork() {
        run();
        Runnable w = work.poll();
        if (w != null) {
            w.run();
        }
        run();
    }

    /** Let time pass: timers fire in order, and everything they lead to runs. */
    public void advance(long millis) {
        long until = now + millis;
        run();
        while (true) {
            Timed next = timers.stream().filter(t -> t.at() <= until)
                    .min(Comparator.comparingLong(Timed::at).thenComparingLong(Timed::seq)).orElse(null);
            if (next == null) {
                break;
            }
            timers.remove(next);
            now = Math.max(now, next.at());
            if (!next.cancelled()[0]) {
                next.task().run();
                run();
            }
        }
        now = until;
    }
}
