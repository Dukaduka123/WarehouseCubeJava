package com.warehousecube.ui.lib;

import java.util.ArrayList;
import java.util.List;

/**
 * Undo and redo for manual adjustment. The history lives in the interface only.
 *
 * @param past    the earlier states, oldest first
 * @param present the state on screen
 * @param future  the states that were undone, the next one to redo first
 */
public record History<T>(List<T> past, T present, List<T> future) {
    /** The most steps that can be undone. */
    public static final int MAX_HISTORY = 100;

    public static <T> History<T> startHistory(T present) {
        return new History<>(List.of(), present, List.of());
    }

    /** A new state: the present one joins the past (bounded), and nothing is left to redo. */
    public static <T> History<T> commit(History<T> h, T next) {
        List<T> past = new ArrayList<>(h.past.size() + 1);
        past.addAll(h.past);
        past.add(h.present);
        if (past.size() > MAX_HISTORY) {
            past = new ArrayList<>(past.subList(past.size() - MAX_HISTORY, past.size()));
        }
        return new History<>(past, next, List.of());
    }

    /** One step back. The same history when there is nothing to undo. */
    public static <T> History<T> undo(History<T> h) {
        if (h.past.isEmpty()) {
            return h;
        }
        List<T> future = new ArrayList<>(h.future.size() + 1);
        future.add(h.present);
        future.addAll(h.future);
        return new History<>(new ArrayList<>(h.past.subList(0, h.past.size() - 1)), h.past.get(h.past.size() - 1), future);
    }

    /** One step forward again. The same history when there is nothing to redo. */
    public static <T> History<T> redo(History<T> h) {
        if (h.future.isEmpty()) {
            return h;
        }
        List<T> past = new ArrayList<>(h.past.size() + 1);
        past.addAll(h.past);
        past.add(h.present);
        return new History<>(past, h.future.get(0), new ArrayList<>(h.future.subList(1, h.future.size())));
    }

    public static <T> boolean canUndo(History<T> h) {
        return h != null && !h.past.isEmpty();
    }

    public static <T> boolean canRedo(History<T> h) {
        return h != null && !h.future.isEmpty();
    }
}
