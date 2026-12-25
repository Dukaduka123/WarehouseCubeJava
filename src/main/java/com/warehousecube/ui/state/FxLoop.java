package com.warehousecube.ui.state;

import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javafx.animation.AnimationTimer;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.util.Duration;

/**
 * The loop of the running application: the JavaFX thread is the interface thread, and one
 * daemon thread makes the backend calls in order.
 */
public final class FxLoop implements Loop {
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "backend-calls");
        t.setDaemon(true);
        return t;
    });
    private final ArrayDeque<Runnable> micro = new ArrayDeque<>();
    private boolean inTask;
    private boolean drainScheduled;

    private void runTask(Runnable task) {
        boolean outer = inTask;
        inTask = true;
        try {
            task.run();
        } catch (Throwable t) {
            t.printStackTrace();
        } finally {
            if (!outer) {
                try {
                    drain();
                } finally {
                    inTask = false;
                }
            }
        }
    }

    private void drain() {
        Runnable job;
        while ((job = micro.poll()) != null) {
            try {
                job.run();
            } catch (Throwable t) {
                t.printStackTrace();
            }
        }
    }

    @Override
    public void post(Runnable task) {
        Platform.runLater(() -> runTask(task));
    }

    @Override
    public Cancel later(long millis, Runnable task) {
        Timeline timer = new Timeline(new KeyFrame(Duration.millis(Math.max(1, millis)), e -> runTask(task)));
        timer.play();
        return timer::stop;
    }

    @Override
    public void micro(Runnable job) {
        micro.add(job);
        if (!inTask && !drainScheduled) {
            // called from an event handler of the window: run when that handler has returned
            drainScheduled = true;
            Platform.runLater(() -> {
                drainScheduled = false;
                runTask(() -> {
                });
            });
        }
    }

    @Override
    public void background(Runnable work) {
        worker.execute(work);
    }

    @Override
    public void frames(int n, Runnable task) {
        if (n <= 0) {
            runTask(task);
            return;
        }
        int[] left = {n};
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (--left[0] <= 0) {
                    stop();
                    runTask(task);
                }
            }
        }.start();
    }

    @Override
    public boolean isUiThread() {
        return Platform.isFxApplicationThread();
    }

    /** Stop the worker. Calls that were not started yet are dropped. */
    public void shutdown() {
        worker.shutdownNow();
    }
}
