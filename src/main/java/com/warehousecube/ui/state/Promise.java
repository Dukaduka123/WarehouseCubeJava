package com.warehousecube.ui.state;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The outcome of something that finishes later: a value, or a failure.
 *
 * <p>Listeners always run on the interface thread, and never inside the call that registers
 * them or the call that settles the promise: they run right after the code that is running
 * now has returned. So state read before {@code then} is still the state when {@code then}
 * returns, and code written as a chain reads in the order it runs.
 *
 * <pre>{@code
 * store.saveProject(false).then(saved -> { if (saved) close(); return null; });
 * api.checkTruck(truck)
 *    .then(r -> Docs.maps(r, "problems"))
 *    .rescue(e -> List.of());
 * }</pre>
 */
public final class Promise<T> {
    private final Loop loop;
    private boolean settled;
    private boolean handled;
    private T value;
    private Throwable error;
    private List<Runnable> waiting = new ArrayList<>();

    /** A promise that its maker settles with {@link #resolve} or {@link #reject}. */
    public Promise(Loop loop) {
        this.loop = loop;
    }

    public static <T> Promise<T> resolved(Loop loop, T value) {
        Promise<T> p = new Promise<>(loop);
        p.settle(value, null);
        return p;
    }

    public static <T> Promise<T> rejected(Loop loop, Throwable error) {
        Promise<T> p = new Promise<>(loop);
        p.settle(null, error);
        return p;
    }

    /** Settles with a value. The first settlement counts; later ones are ignored. Callable from any thread. */
    public void resolve(T v) {
        if (loop.isUiThread()) {
            settle(v, null);
        } else {
            loop.post(() -> settle(v, null));
        }
    }

    /** Settles with a failure. The first settlement counts; later ones are ignored. Callable from any thread. */
    public void reject(Throwable e) {
        Throwable cause = e == null ? new IllegalStateException("rejected") : e;
        if (loop.isUiThread()) {
            settle(null, cause);
        } else {
            loop.post(() -> settle(null, cause));
        }
    }

    private void settle(T v, Throwable e) {
        if (settled) {
            return;
        }
        settled = true;
        value = v;
        error = e;
        List<Runnable> run = waiting;
        waiting = null;
        for (Runnable r : run) {
            loop.micro(r);
        }
        if (e != null && run.isEmpty()) {
            // a failure nobody listens to is a programming error worth seeing, unless a listener arrives in time
            loop.micro(() -> {
                if (!handled && !(e instanceof ApiError)) {
                    e.printStackTrace();
                }
            });
        }
    }

    private void listen(Runnable r) {
        handled = true;
        if (settled) {
            loop.micro(r);
        } else {
            waiting.add(r);
        }
    }

    public boolean isSettled() {
        return settled;
    }

    /** The value, when the promise was settled with one; null before that and after a failure. */
    public T value() {
        return value;
    }

    /** The failure, when the promise was settled with one. */
    public Throwable error() {
        return error;
    }

    /** The loop this promise calls its listeners on. */
    public Loop loop() {
        return loop;
    }

    /** What to make of the value. A failure passes through; an exception thrown by {@code f} becomes the failure. */
    public <R> Promise<R> then(Function<? super T, ? extends R> f) {
        Promise<R> out = new Promise<>(loop);
        listen(() -> {
            if (error != null) {
                out.settle(null, error);
                return;
            }
            R r;
            try {
                r = f.apply(value);
            } catch (Throwable t) {
                out.settle(null, t);
                return;
            }
            out.settle(r, null);
        });
        return out;
    }

    /** Like {@link #then} for a step that itself finishes later. */
    public <R> Promise<R> thenAsync(Function<? super T, Promise<R>> f) {
        Promise<R> out = new Promise<>(loop);
        listen(() -> {
            if (error != null) {
                out.settle(null, error);
                return;
            }
            Promise<R> inner;
            try {
                inner = f.apply(value);
            } catch (Throwable t) {
                out.settle(null, t);
                return;
            }
            follow(inner, out);
        });
        return out;
    }

    private static <R> void follow(Promise<R> inner, Promise<R> out) {
        if (inner == null) {
            out.settle(null, null);
            return;
        }
        inner.listen(() -> out.settle(inner.value, inner.error));
    }

    /** Run something with the value and pass nothing on. */
    public Promise<Void> thenRun(Consumer<? super T> f) {
        return then(v -> {
            f.accept(v);
            return null;
        });
    }

    /** What to give instead when there was a failure. A value passes through. */
    public Promise<T> rescue(Function<Throwable, ? extends T> f) {
        Promise<T> out = new Promise<>(loop);
        listen(() -> {
            if (error == null) {
                out.settle(value, null);
                return;
            }
            T r;
            try {
                r = f.apply(error);
            } catch (Throwable t) {
                out.settle(null, t);
                return;
            }
            out.settle(r, null);
        });
        return out;
    }

    /** Like {@link #rescue} for a replacement that itself finishes later. */
    public Promise<T> rescueAsync(Function<Throwable, Promise<T>> f) {
        Promise<T> out = new Promise<>(loop);
        listen(() -> {
            if (error == null) {
                out.settle(value, null);
                return;
            }
            Promise<T> inner;
            try {
                inner = f.apply(error);
            } catch (Throwable t) {
                out.settle(null, t);
                return;
            }
            follow(inner, out);
        });
        return out;
    }

    /** Something to run in either case. The outcome passes through, unless {@code r} throws. */
    public Promise<T> finallyDo(Runnable r) {
        Promise<T> out = new Promise<>(loop);
        listen(() -> {
            try {
                r.run();
            } catch (Throwable t) {
                out.settle(null, t);
                return;
            }
            out.settle(value, error);
        });
        return out;
    }

    /** Settled when every one of the promises is; fails with the first failure. */
    public static Promise<Void> all(Loop loop, List<? extends Promise<?>> promises) {
        Promise<Void> out = new Promise<>(loop);
        if (promises.isEmpty()) {
            out.settle(null, null);
            return out;
        }
        int[] left = {promises.size()};
        for (Promise<?> p : promises) {
            p.listen(() -> {
                if (p.error != null) {
                    out.settle(null, p.error);
                } else if (--left[0] == 0) {
                    out.settle(null, null);
                }
            });
        }
        return out;
    }
}
