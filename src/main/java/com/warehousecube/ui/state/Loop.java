package com.warehousecube.ui.state;

/**
 * Where the interface's work runs: one interface thread on which every piece of state is read
 * and written, and one background worker that makes the backend calls in the order asked.
 *
 * <p>The application uses {@link FxLoop}. Tests use a loop with a clock they move by hand.
 */
public interface Loop {

    /** Something that was scheduled and can still be called off. */
    interface Cancel {
        void cancel();
    }

    /** Run a task on the interface thread, after what is already waiting there. Callable from any thread. */
    void post(Runnable task);

    /** Run a task on the interface thread after a delay. Interface thread only. */
    Cancel later(long millis, Runnable task);

    /**
     * Run a short job as soon as the code that is running now has returned, before anything
     * scheduled with {@link #post} or {@link #later}. Interface thread only. Promises use it
     * to call their listeners.
     */
    void micro(Runnable job);

    /** Run work off the interface thread. Work is done one piece at a time, in the order given. */
    void background(Runnable work);

    /** Run a task once the window has been drawn {@code n} more times. Interface thread only. */
    void frames(int n, Runnable task);

    /** Is the caller on the interface thread? */
    boolean isUiThread();
}
