package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.List;

/**
 * One way of running a pass: item ordering plus placement preferences.
 *
 * @param heightCap      share of the trailer height that may be used
 * @param byStop         load the last delivery stop first
 * @param fill           "points": go corner by corner from the front wall and put in the first item
 *                       that fits (fills every gap before moving on, the way a loader works);
 *                       "items": go item by item and put each into the first corner it fits
 * @param strictPriority finish a priority level before starting the next
 * @param byGroup        order by order, the smallest order first
 */
public record Variant(String ordering, String orient, boolean longFirst, double heightCap, boolean byStop,
                      String fill, boolean strictPriority, boolean byGroup) {

    public Variant() {
        this("largest volume first");
    }

    public Variant(String ordering) {
        this(ordering, "flat", true, 1.0, false, "points", false, false);
    }

    public String label() {
        List<String> parts = new ArrayList<>();
        if (byGroup) {
            parts.add("order by order");
        }
        if (byStop) {
            parts.add("last stop first");
        }
        parts.add(ordering);
        if ("tall".equals(orient)) {
            parts.add("standing tall");
        } else if ("wall".equals(orient)) {
            parts.add("thin walls");
        }
        if (!longFirst) {
            parts.add("long freight in turn");
        }
        if (heightCap < 1.0) {
            parts.add("stacked to " + Py.round(heightCap * 100) + "% height");
        }
        if ("v1".equals(orient)) {
            parts.add("as v1");
        } else if ("points".equals(fill)) {
            parts.add("gap by gap");
        }
        return String.join(", ", parts);
    }

    public Variant withOrdering(String v) {
        return new Variant(v, orient, longFirst, heightCap, byStop, fill, strictPriority, byGroup);
    }

    public Variant withOrient(String v) {
        return new Variant(ordering, v, longFirst, heightCap, byStop, fill, strictPriority, byGroup);
    }

    public Variant withLongFirst(boolean v) {
        return new Variant(ordering, orient, v, heightCap, byStop, fill, strictPriority, byGroup);
    }

    public Variant withHeightCap(double v) {
        return new Variant(ordering, orient, longFirst, v, byStop, fill, strictPriority, byGroup);
    }

    public Variant withByStop(boolean v) {
        return new Variant(ordering, orient, longFirst, heightCap, v, fill, strictPriority, byGroup);
    }

    public Variant withFill(String v) {
        return new Variant(ordering, orient, longFirst, heightCap, byStop, v, strictPriority, byGroup);
    }

    public Variant withStrictPriority(boolean v) {
        return new Variant(ordering, orient, longFirst, heightCap, byStop, fill, v, byGroup);
    }

    public Variant withByGroup(boolean v) {
        return new Variant(ordering, orient, longFirst, heightCap, byStop, fill, strictPriority, v);
    }
}
