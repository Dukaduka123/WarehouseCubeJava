package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Units;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Words and colours shared by the pallet sections. No controls in here. */
public final class Labels {
    private Labels() {
    }

    /** Packing status of a line, an order or a pallet, in words. Keys: {@code in_packing}, {@code packed}. */
    public static final Map<String, String> PACKING_LABEL = ordered("in_packing", "In Packing", "packed", "Packed");

    /** Loading status of a pallet, in words. Keys: {@code not_ready}, {@code ready}, {@code assigned}, {@code loaded}, {@code exception}. */
    public static final Map<String, String> LOADING_LABEL = ordered(
            "not_ready", "Not Ready", "ready", "Ready to Load", "assigned", "Assigned", "loaded", "Loaded", "exception", "Exception");

    /** The mood a loading status is shown in. */
    public static final Map<String, Tone> LOADING_TONE = Collections.unmodifiableMap(tones());

    private static Map<String, Tone> tones() {
        Map<String, Tone> m = new LinkedHashMap<>();
        m.put("not_ready", Tone.NEUTRAL);
        m.put("ready", Tone.INFO);
        m.put("assigned", Tone.INFO);
        m.put("loaded", Tone.SUCCESS);
        m.put("exception", Tone.DANGER);
        return m;
    }

    /**
     * What a unit of a plan is shown as: its kind ({@code loaded}, {@code ready},
     * {@code in_packing}, {@code forecast}), or what it is when it is not an ordinary pallet
     * ({@code loose}, {@code consolidated}). {@code now} (may be null) is the kind the unit has
     * at this moment, when that differs from the kind the plan recorded.
     */
    public static String showKind(Map<String, Object> unit, String now) {
        String kind = now != null ? now : Docs.str(unit, "kind");
        if ("loaded".equals(kind)) {
            return "loaded";
        }
        if (truthy(unit.get("loose"))) {
            return "loose";
        }
        if (truthy(unit.get("consolidation"))) {
            return "consolidated";
        }
        return kind;
    }

    public static String showKind(Map<String, Object> unit) {
        return showKind(unit, null);
    }

    private static boolean truthy(Object v) {
        if (v == null || Boolean.FALSE.equals(v)) {
            return false;
        }
        if (v instanceof Number n) {
            return n.doubleValue() != 0 && !Double.isNaN(n.doubleValue());
        }
        return !(v instanceof CharSequence s) || s.length() > 0;
    }

    /** Colours of pallets in the trailer. Each is named in the legend: colour is not the only cue. */
    public static final Map<String, String> KIND_COLOR = ordered(
            "loaded", "#2f9e6b", "ready", "#2f6fd6", "in_packing", "#e0932a", "forecast", "#8d97a6", "loose", "#8b5fbf", "consolidated", "#1c9aa0");

    public static final Map<String, String> KIND_LABEL = ordered(
            "loaded", "Loaded (confirmed)", "ready", "Packed, ready to load", "in_packing", "In packing (forecast)",
            "forecast", "Future pallet (forecast)", "loose", "Loose freight, on no pallet",
            "consolidated", "Consolidated pallet (confirm the transfers before loading)");

    /** Drawn see-through: freight that is not there yet in the form the plan shows. */
    public static final Map<String, Boolean> KIND_GLASS = Collections.unmodifiableMap(glass());

    private static Map<String, Boolean> glass() {
        Map<String, Boolean> m = new LinkedHashMap<>();
        m.put("loaded", false);
        m.put("ready", false);
        m.put("in_packing", true);
        m.put("forecast", true);
        m.put("loose", false);
        m.put("consolidated", false);
        return m;
    }

    public static final String DECK_COLOR = "#b08a5a";
    public static final String UNVERIFIED = "#c2410c";

    /**
     * Colour and legend text of an airbag in the trailer: a bright colour no kind of pallet has, far from the blues, the
     * purple, the oranges and the tan of the freight in both themes; drawn solid, so that it is seen between the freight.
     */
    public static final String AIRBAG_COLOR = "#b8f02a";
    public static final String AIRBAG_LABEL = "Airbag";

    /** Where a pallet goes, in the loader's words and units. {@code lengthUnit} is the unit lengths are shown in. */
    public static String positionText(Map<String, Object> unit, String lengthUnit) {
        Double x = Docs.num(unit, "x");
        Double y = Docs.num(unit, "y");
        if (!truthy(unit.get("placed")) || x == null || y == null) {
            return "No position";
        }
        String where = Units.formatLength(x, lengthUnit) + " from the front wall, " + Units.formatLength(y, lengthUnit) + " from the left wall";
        Object on = unit.get("on");
        return truthy(on) ? "ON TOP OF " + on + " (" + where + ")" : "On the floor, " + where;
    }

    /** A gross weight for reading; a weight that is not known is said to be so. */
    public static String grossText(Double kg, String weightUnit) {
        return kg == null ? "not known" : Units.formatWeight(kg, weightUnit);
    }

    private static Map<String, String> ordered(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return Collections.unmodifiableMap(m);
    }
}
