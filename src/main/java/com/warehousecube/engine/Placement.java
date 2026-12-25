package com.warehousecube.engine;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** One unit of freight at its place in the trailer, as one step of the loading order. */
public final class Placement {
    private static final int[] NONE = new int[0];

    public int step;
    public ItemType item;
    /** Which copy of this item type (1..quantity). */
    public int unit;
    public double x;
    public double y;
    public double z;
    /** Size along truck length. */
    public double l;
    /** Size across truck width. */
    public double w;
    /** Height. */
    public double h;
    /** Index of {@code item} in the list given to the engine. */
    public int line = 0;
    /** Share of the base resting on the floor or on freight. */
    public double support = 1.0;
    /** Steps of the placements it rests on (empty = on the floor). */
    public int[] on = NONE;
    /** "clear" | "blocked" | "unchecked": straight path from the doors. */
    public String access = "unchecked";
    /** How far the loader reaches over product to set it down (cm). */
    public double reach = 0.0;
    /** Estimated weight resting on top of it (kg). */
    public double loadAbove = 0.0;
    /** Assessment flags, e.g. "tip_risk", "reach_exceeded". */
    public List<String> flags = List.of();

    public Placement(int step, ItemType item, int unit, double x, double y, double z, double l, double w, double h) {
        this.step = step;
        this.item = item;
        this.unit = unit;
        this.x = x;
        this.y = y;
        this.z = z;
        this.l = l;
        this.w = w;
        this.h = h;
    }

    public Placement(int step, ItemType item, int unit, double x, double y, double z, double l, double w, double h,
                     int line) {
        this(step, item, unit, x, y, z, l, w, h);
        this.line = line;
    }

    /** Every field, in declaration order. */
    public Placement(int step, ItemType item, int unit, double x, double y, double z, double l, double w, double h, int line, double support, int[] on, String access, double reach, double loadAbove, List<String> flags) {
        this.step = step;
        this.item = item;
        this.unit = unit;
        this.x = x;
        this.y = y;
        this.z = z;
        this.l = l;
        this.w = w;
        this.h = h;
        this.line = line;
        this.support = support;
        this.on = on;
        this.access = access;
        this.reach = reach;
        this.loadAbove = loadAbove;
        this.flags = flags;
    }

    public double x2() {
        return x + l;
    }

    public double y2() {
        return y + w;
    }

    public double z2() {
        return z + h;
    }

    public boolean rotated() {
        return !(l == item.length && w == item.width && h == item.height);
    }

    /**
     * How the item is turned relative to the way its size was entered.
     *
     * <ul>
     * <li>"none" as entered</li>
     * <li>"spun" turned a quarter turn on the floor</li>
     * <li>"side" laid on its side (entered width is now vertical)</li>
     * <li>"end" stood on its end (entered length is now vertical)</li>
     * </ul>
     */
    public String turn() {
        ItemType it = item;
        if (l == it.length && w == it.width && h == it.height) {
            return "none";
        }
        if (Math.abs(h - it.height) < Models.EPS) {
            return "spun";
        }
        if (Math.abs(h - it.length) < Models.EPS && Math.abs(it.length - it.width) > Models.EPS) {
            return "end";
        }
        return "side";
    }

    /** A copy with the same values (the item is shared). */
    public Placement copy() {
        return new Placement(step, item, unit, x, y, z, l, w, h, line, support, on, access, reach, loadAbove, flags);
    }

    public Placement withStep(int v) {
        Placement p = copy();
        p.step = v;
        return p;
    }

    public Placement withItem(ItemType v) {
        Placement p = copy();
        p.item = v;
        return p;
    }

    public Placement withUnit(int v) {
        Placement p = copy();
        p.unit = v;
        return p;
    }

    public Placement withX(double v) {
        Placement p = copy();
        p.x = v;
        return p;
    }

    public Placement withY(double v) {
        Placement p = copy();
        p.y = v;
        return p;
    }

    public Placement withZ(double v) {
        Placement p = copy();
        p.z = v;
        return p;
    }

    public Placement withL(double v) {
        Placement p = copy();
        p.l = v;
        return p;
    }

    public Placement withW(double v) {
        Placement p = copy();
        p.w = v;
        return p;
    }

    public Placement withH(double v) {
        Placement p = copy();
        p.h = v;
        return p;
    }

    public Placement withLine(int v) {
        Placement p = copy();
        p.line = v;
        return p;
    }

    public Placement withSupport(double v) {
        Placement p = copy();
        p.support = v;
        return p;
    }

    public Placement withOn(int[] v) {
        Placement p = copy();
        p.on = v;
        return p;
    }

    public Placement withAccess(String v) {
        Placement p = copy();
        p.access = v;
        return p;
    }

    public Placement withReach(double v) {
        Placement p = copy();
        p.reach = v;
        return p;
    }

    public Placement withLoadAbove(double v) {
        Placement p = copy();
        p.loadAbove = v;
        return p;
    }

    public Placement withFlags(List<String> v) {
        Placement p = copy();
        p.flags = v;
        return p;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Placement p && step == p.step
                && Objects.equals(item, p.item)
                && unit == p.unit
                && x == p.x
                && y == p.y
                && z == p.z
                && l == p.l
                && w == p.w
                && h == p.h
                && line == p.line
                && support == p.support
                && Arrays.equals(on, p.on)
                && Objects.equals(access, p.access)
                && reach == p.reach
                && loadAbove == p.loadAbove
                && Objects.equals(flags, p.flags);
    }

    @Override
    public int hashCode() {
        return Objects.hash(step, unit, x, y, z, l, w, h, line);
    }

    @Override
    public String toString() {
        return "Placement(step=" + step + ", item=" + (item == null ? null : item.itemId) + ", unit=" + unit + ", x=" + x
                + ", y=" + y + ", z=" + z + ", l=" + l + ", w=" + w + ", h=" + h + ")";
    }
}
