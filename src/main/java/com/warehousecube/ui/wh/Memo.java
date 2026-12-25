package com.warehousecube.ui.wh;

import java.util.HashMap;
import java.util.Map;

/**
 * Remembers what each part of a screen was last built from, so that a part is built again
 * only when what it shows is another value: {@code if (memo.changed("header", a, b)) { rebuild }}.
 */
public final class Memo {
    private final Map<String, Object[]> last = new HashMap<>();

    /** Did the values of this part change since the last call (or is this the first)? Remembers the new values. */
    public boolean changed(String part, Object... values) {
        Object[] before = last.put(part, values.clone());
        return before == null || !Watch.same(before, values);
    }

    /** Forget a part: the next call for it says "changed". */
    public void forget(String part) {
        last.remove(part);
    }
}
