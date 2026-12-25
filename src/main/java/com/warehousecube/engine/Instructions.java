package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.List;

/** Plain-language loading instructions for one step of a plan. */
public final class Instructions {
    private Instructions() {
    }

    public static final double CM_PER_IN = 2.54;

    /** One decimal, without a trailing zero or point. */
    static String num(double v) {
        String s = Py.fixed(v, 1);
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '0') {
            end--;
        }
        while (end > 0 && s.charAt(end - 1) == '.') {
            end--;
        }
        return s.substring(0, end);
    }

    public static String fmtLength(double cm) {
        return fmtLength(cm, "cm");
    }

    public static String fmtLength(double cm, String unit) {
        if ("in".equals(unit)) {
            return num(cm / CM_PER_IN) + " in";
        }
        return Py.fixed(cm, 0) + " cm";
    }

    public static String fmtSize(double cm) {
        return fmtSize(cm, "cm");
    }

    public static String fmtSize(double cm, String unit) {
        return "in".equals(unit) ? num(cm / CM_PER_IN) : Py.general(cm);
    }

    public static String describe(Placement p, Truck truck) {
        return describe(p, truck, null, "cm");
    }

    public static String describe(Placement p, Truck truck, List<Placement> placements) {
        return describe(p, truck, placements, "cm");
    }

    /**
     * Instruction for one loading step.
     *
     * <p>{@code describe(p, truck)} gives three lines: what to load, where, and how it is turned.
     * When the full plan is passed as {@code placements}, the text names what the item is stacked
     * on, and handling notes are added.
     */
    public static String describe(Placement p, Truck truck, List<Placement> placements, String unit) {
        ItemType it = p.item;
        String where;
        if (p.z < Models.EPS) {
            where = "on the floor";
        } else if (placements != null && !placements.isEmpty() && p.on.length > 0) {
            List<String> below = new ArrayList<>();
            for (int k = 0; k < Math.min(2, p.on.length); k++) {
                Placement q = placements.get(p.on[k] - 1);
                below.add(q.item.name + " (#" + q.unit + ")");
            }
            String more = p.on.length > 2 ? " and " + (p.on.length - 2) + " more" : "";
            where = "on top of " + String.join(" and ", below) + more + ", " + fmtLength(p.z, unit) + " up";
        } else {
            where = "stacked " + fmtLength(p.z, unit) + " up";
        }
        String side = p.y < Models.EPS ? "against the left wall"
                : Math.abs(p.y2() - truck.width) < Models.EPS ? "against the right wall"
                : fmtLength(p.y, unit) + " from the left wall";
        String front = p.x < Models.EPS ? "against the front wall" : fmtLength(p.x, unit) + " from the front wall";
        String turn = p.rotated() ? "Turn it so it is" : "It is";
        String sizeUnit = "in".equals(unit) ? " (inches)" : "";
        List<String> lines = new ArrayList<>();
        lines.add("Load " + it.name + " (" + it.itemId + ", #" + p.unit + ").");
        lines.add("Place it " + where + ", " + front + ", " + side + ".");
        lines.add(turn + " " + fmtSize(p.l, unit) + " long x " + fmtSize(p.w, unit) + " wide x " + fmtSize(p.h, unit)
                + " high" + sizeUnit + ".");
        if (placements != null) {
            List<String> notes = handlingNotes(p);
            if (!notes.isEmpty()) {
                lines.add(String.join(" ", notes));
            }
        }
        return String.join("\n", lines);
    }

    public static List<String> handlingNotes(Placement p) {
        ItemType it = p.item;
        List<String> notes = new ArrayList<>();
        if (it.fragile) {
            notes.add("Fragile: handle with care.");
        }
        if (it.topLoadLimit() <= 0) {
            notes.add("Nothing goes on top of it.");
        }
        if (it.rotationMode().equals("upright")) {
            notes.add("Keep it upright.");
        } else if (it.rotationMode().equals("fixed")) {
            notes.add("Do not turn it.");
        }
        if ("irregular".equals(it.freightType)) {
            notes.add("Odd shape: the plan uses its outer box.");
        }
        if (p.flags.contains("tip_risk")) {
            notes.add("Tall stack: secure it so it cannot tip.");
        }
        if (p.flags.contains("reach_exceeded")) {
            notes.add("Out of normal reach by " + Py.fixed(p.reach, 0) + " cm: use a step or a second person.");
        }
        if ("blocked".equals(p.access)) {
            notes.add("Earlier freight is in the way of this spot.");
        }
        return notes;
    }
}
