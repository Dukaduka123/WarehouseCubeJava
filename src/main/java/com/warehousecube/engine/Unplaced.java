package com.warehousecube.engine;

import java.util.Objects;

/** Units of one freight line that were left behind, and why. */
public final class Unplaced {
    public int line;
    public ItemType item;
    public int count;
    /**
     * "space" | "payload" | "size" | "door" | "time", and from the rules: "segregation" (may not
     * share a trailer with freight that is on it), "equipment" (not allowed in this kind of
     * equipment), "zone" (its loading zone does not exist or is too small), "group" (left out so
     * that its order stays complete), "set" (would be an incomplete set).
     */
    public String reason;

    public Unplaced(int line, ItemType item, int count, String reason) {
        this.line = line;
        this.item = item;
        this.count = count;
        this.reason = reason;
    }

    public Unplaced copy() {
        return new Unplaced(line, item, count, reason);
    }

    public Unplaced withLine(int v) {
        return new Unplaced(v, item, count, reason);
    }

    public Unplaced withItem(ItemType v) {
        return new Unplaced(line, v, count, reason);
    }

    public Unplaced withCount(int v) {
        return new Unplaced(line, item, v, reason);
    }

    public Unplaced withReason(String v) {
        return new Unplaced(line, item, count, v);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Unplaced u && line == u.line && count == u.count && Objects.equals(item, u.item)
                && Objects.equals(reason, u.reason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(line, count, reason);
    }

    @Override
    public String toString() {
        return "Unplaced(line=" + line + ", count=" + count + ", reason=" + reason + ")";
    }
}
