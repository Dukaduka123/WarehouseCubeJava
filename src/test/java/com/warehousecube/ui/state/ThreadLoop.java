package com.warehousecube.ui.state;

import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * A loop with threads of its own and no window: one thread is the interface thread, one makes the
 * backend calls in order, as in the running application ({@link FxLoop}). For tests in which other
 * threads talk to the store, as the server of the loader's phone does.
 */
public final class ThreadLoop implements Loop, AutoCloseable {
    private volatile Thread uiThread;
    private final ScheduledExecutorService ui = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "test-interface");
        t.setDaemon(true);
        uiThread = t;
        return t;
    });
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "test-backend-calls");
        t.setDaemon(true);
        return t;
    });
    private final ArrayDeque<Runnable> micro = new ArrayDeque<>();

    private void runTask(Runnable task) {
        try {
            task.run();
        } catch (Throwable t) {
            t.printStackTrace();
        }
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
        ui.execute(() -> runTask(task));
    }

    @Override
    public Cancel later(long millis, Runnable task) {
        ScheduledFuture<?> timer = ui.schedule(() -> runTask(task), Math.max(1, millis), TimeUnit.MILLISECONDS);
        return () -> timer.cancel(false);
    }

    @Override
    public void micro(Runnable job) {
        micro.add(job);
    }

    @Override
    public void background(Runnable work) {
        worker.execute(work);
    }

    @Override
    public void frames(int n, Runnable task) {
        post(task);
    }

    @Override
    public boolean isUiThread() {
        return Thread.currentThread() == uiThread;
    }

    /** Run something on the interface thread and wait for what it gives. */
    public <T> T on(java.util.function.Supplier<T> work) {
        if (isUiThread()) {
            return work.get();
        }
        CompletableFuture<T> done = new CompletableFuture<>();
        post(() -> {
            try {
                done.complete(work.get());
            } catch (Throwable t) {
                done.completeExceptionally(t);
            }
        });
        try {
            return done.get(120, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Run something on the interface thread and wait until it has run. */
    public void run(Runnable work) {
        on(() -> {
            work.run();
            return null;
        });
    }

    /** Wait until a condition, looked at on the interface thread, holds; false when it did not within the time. */
    public boolean until(java.util.function.BooleanSupplier condition, long millis) {
        long end = System.nanoTime() + millis * 1_000_000L;
        while (System.nanoTime() < end) {
            if (on(condition::getAsBoolean)) {
                return true;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    @Override
    public void close() {
        ui.shutdownNow();
        worker.shutdownNow();
    }
}
