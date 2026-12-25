package com.warehousecube.ui.state;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Short messages that appear at the bottom of the window and leave on their own.
 * The state raises them here; the window shows them.
 */
public final class Toasts {

    /** How long a message stays when nothing else is said, in milliseconds. */
    public static final long DURATION_MS = 4000;

    /**
     * One message.
     *
     * @param kind        {@code success}, {@code error}, {@code info}, {@code warning} or {@code message}
     * @param description a second, quieter line, or null
     */
    public record Toast(long id, String kind, String title, String description, long durationMs) {
    }

    private final List<Toast> history = new ArrayList<>();
    private final List<Consumer<Toast>> listeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<Long>> dismissListeners = new CopyOnWriteArrayList<>();
    private long nextId = 1;

    public long success(String title) {
        return show("success", title, null, DURATION_MS);
    }

    public long success(String title, String description) {
        return show("success", title, description, DURATION_MS);
    }

    public long error(String title) {
        return show("error", title, null, DURATION_MS);
    }

    public long error(String title, String description) {
        return show("error", title, description, DURATION_MS);
    }

    public long info(String title) {
        return show("info", title, null, DURATION_MS);
    }

    public long info(String title, String description) {
        return show("info", title, description, DURATION_MS);
    }

    public long warning(String title) {
        return show("warning", title, null, DURATION_MS);
    }

    public long warning(String title, String description) {
        return show("warning", title, description, DURATION_MS);
    }

    public long message(String title) {
        return show("message", title, null, DURATION_MS);
    }

    public long message(String title, String description) {
        return show("message", title, description, DURATION_MS);
    }

    /** Raise a message of any kind for a chosen time. Returns its id. */
    public long show(String kind, String title, String description, long durationMs) {
        Toast t = new Toast(nextId++, kind, title, description, durationMs);
        history.add(t);
        for (Consumer<Toast> l : listeners) {
            l.accept(t);
        }
        return t.id();
    }

    /** Take a message away before its time. */
    public void dismiss(long id) {
        for (Consumer<Long> l : dismissListeners) {
            l.accept(id);
        }
    }

    /** Be told of every message raised from now on. */
    public void onToast(Consumer<Toast> listener) {
        listeners.add(listener);
    }

    /** Be told when a message is taken away with {@link #dismiss}. */
    public void onDismiss(Consumer<Long> listener) {
        dismissListeners.add(listener);
    }

    /** Every message raised so far, oldest first. */
    public List<Toast> history() {
        return List.copyOf(history);
    }

    /** Forget the messages raised so far (the ones on screen stay). */
    public void clearHistory() {
        history.clear();
    }
}
