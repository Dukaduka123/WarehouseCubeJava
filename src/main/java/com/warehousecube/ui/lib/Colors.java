package com.warehousecube.ui.lib;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.DoubleFunction;
import java.util.function.Function;

/**
 * Colours of freight in the 3D view.
 *
 * <p>Hues come from one categorical palette, used in a fixed order (it was checked for both
 * themes and for colour blindness). Yellow is left out on purpose: it marks the item that is
 * being loaded now. A load can have thousands of SKUs and nobody can tell thousands of colours
 * apart, so the classes with the most loaded volume get a hue and the rest share "Other".
 * Ordered quantities (weight, loading sequence) use one hue from light to dark, in a few named
 * bands. Colour is never the only cue: the legend names every class and every unit can be
 * inspected.
 *
 * <p>A theme is {@code "light"} or {@code "dark"}; what to colour by is one of
 * {@code sku, category, destination, weight, sequence, type}.
 */
public final class Colors {
    private Colors() {
    }

    /** One colour in both themes. */
    public record Swatch(String light, String dark) {
        public String of(String theme) {
            return "dark".equals(theme) ? dark : light;
        }
    }

    private static final Swatch BLUE = new Swatch("#257de0", "#338ced");
    private static final Swatch ORANGE = new Swatch("#f47230", "#e76624");
    private static final Swatch AQUA = new Swatch("#00b894", "#00a888");
    private static final Swatch VIOLET = new Swatch("#6a4ce2", "#9887ef");
    private static final Swatch MAGENTA = new Swatch("#ee7fac", "#e24d8b");
    private static final Swatch GREEN = new Swatch("#008a17", "#0aac23");
    private static final Swatch RED = new Swatch("#ec4647", "#eb6263");

    public static final Swatch NEUTRAL = new Swatch("#8792a2", "#7d8798");
    /** The item to load now (and nothing else) is yellow. */
    public static final String HIGHLIGHT = "#ffd400";

    public static final Map<String, Swatch> TYPE_COLORS;
    public static final List<String> TYPE_ORDER = List.of("carton", "pallet", "crate", "long", "appliance", "irregular", "furniture");
    public static final Map<String, String> TYPE_LABELS;

    static {
        Map<String, Swatch> colors = new LinkedHashMap<>();
        colors.put("carton", NEUTRAL);
        colors.put("pallet", BLUE);
        colors.put("crate", ORANGE);
        colors.put("long", AQUA);
        colors.put("appliance", VIOLET);
        colors.put("irregular", MAGENTA);
        colors.put("furniture", GREEN);
        TYPE_COLORS = Collections.unmodifiableMap(colors);
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("carton", "Carton");
        labels.put("pallet", "Pallet");
        labels.put("crate", "Crate");
        labels.put("long", "Long item");
        labels.put("appliance", "Appliance");
        labels.put("furniture", "Furniture");
        labels.put("irregular", "Irregular (bounding box)");
        TYPE_LABELS = Collections.unmodifiableMap(labels);
    }

    /** One hue, light to dark: for things that have an order. */
    private static final List<String> RAMP_LIGHT = List.of("#a9cdf6", "#84b9f3", "#519ced", "#257de0", "#1b64be", "#0f4a96");
    private static final List<String> RAMP_DARK = List.of("#cce3fd", "#9dc8f7", "#6aabf1", "#338ced", "#2370cd", "#1757ac");
    private static final List<Swatch> SLOTS = List.of(BLUE, ORANGE, AQUA, VIOLET, MAGENTA, GREEN, RED);
    public static final int MAX_CLASS_COLORS = SLOTS.size();

    public static final List<Units.Option> COLOR_BY = List.of(
            new Units.Option("sku", "SKU"),
            new Units.Option("category", "Category"),
            new Units.Option("destination", "Destination"),
            new Units.Option("weight", "Weight"),
            new Units.Option("sequence", "Loading sequence"),
            new Units.Option("type", "Freight type"));

    /** One line of the legend: a class, its colour and how many placed units it has. */
    public record LegendEntry(String key, String label, String color, long count) {
    }

    /** The colours of one plan. */
    public static final class ColorScheme {
        private final Function<Map<String, Object>, String> colorOf;
        private final Function<Map<String, Object>, String> keyOf;
        private final List<LegendEntry> legend;
        private final String note;

        ColorScheme(Function<Map<String, Object>, String> colorOf, Function<Map<String, Object>, String> keyOf, List<LegendEntry> legend, String note) {
            this.colorOf = colorOf;
            this.keyOf = keyOf;
            this.legend = Collections.unmodifiableList(legend);
            this.note = note;
        }

        /** The colour of a placed unit. */
        public String colorOf(Map<String, Object> placement) {
            return colorOf.apply(placement);
        }

        /** Legend key of a placed unit (what the legend toggles hide). */
        public String keyOf(Map<String, Object> placement) {
            return keyOf.apply(placement);
        }

        public List<LegendEntry> legend() {
            return legend;
        }

        /** Said under the legend when it needs a word of explanation; null when it does not. */
        public String note() {
            return note;
        }
    }

    private static String text(Map<String, Object> doc, String key) {
        String s = Docs.str(doc, key);
        return s == null ? "" : s;
    }

    /** The index of the placement's line, or -1 when it has none in the list. */
    private static int lineIndex(Map<String, Object> p, int size) {
        Double i = Docs.num(p, "line");
        if (i == null || i < 0 || i >= size || !Js.isInteger(i)) {
            return -1;
        }
        return (int) i.doubleValue();
    }

    private static Map<String, Object> lineOf(List<Map<String, Object>> lines, Map<String, Object> p) {
        int i = lineIndex(p, lines.size());
        return i < 0 ? null : lines.get(i);
    }

    private static String unknownColor(String theme) {
        return "light".equals(theme) ? "#c3c9d2" : "#4b5462";
    }

    /** Classes by name: the biggest (by loaded volume) get a hue, the rest are "Other". */
    private static ColorScheme byClass(List<Map<String, Object>> lines, List<Map<String, Object>> placements, String theme, String prefix,
            Function<Map<String, Object>, String> classOf, String emptyLabel, String noun) {
        Map<String, Long> units = new LinkedHashMap<>();
        Map<String, Double> volume = new LinkedHashMap<>();
        List<String> lineClass = new ArrayList<>(lines.size());
        for (Map<String, Object> l : lines) {
            lineClass.add(Js.trim(classOf.apply(l)));
        }
        Function<Map<String, Object>, String> classOfPlacement = p -> {
            int i = lineIndex(p, lineClass.size());
            return i < 0 ? "" : lineClass.get(i);
        };
        for (Map<String, Object> p : placements) {
            String c = classOfPlacement.apply(p);
            units.merge(c, 1L, Long::sum);
            volume.merge(c, Docs.num(p, "l", Double.NaN) * Docs.num(p, "w", Double.NaN) * Docs.num(p, "h", Double.NaN), Double::sum);
        }
        Collator collator = Collator.getInstance(Locale.ROOT);
        List<String> ranked = new ArrayList<>();
        for (String c : units.keySet()) {
            if (!c.isEmpty()) {
                ranked.add(c);
            }
        }
        ranked.sort((a, b) -> {
            double d = volume.get(b) - volume.get(a);
            if (d != 0 && !Double.isNaN(d)) {
                return d < 0 ? -1 : 1;
            }
            return collator.compare(a, b);
        });
        List<String> named = ranked.subList(0, Math.min(MAX_CLASS_COLORS, ranked.size()));
        Map<String, String> slot = new LinkedHashMap<>();
        for (int i = 0; i < named.size(); i++) {
            slot.put(named.get(i), SLOTS.get(i).of(theme));
        }
        List<LegendEntry> legend = new ArrayList<>();
        for (String c : named) {
            legend.add(new LegendEntry(prefix + ":" + c, c, slot.get(c), units.get(c)));
        }
        List<String> rest = ranked.subList(named.size(), ranked.size());
        if (!rest.isEmpty()) {
            long n = 0;
            for (String c : rest) {
                n += units.get(c);
            }
            legend.add(new LegendEntry(prefix + ":~other", "Other (" + rest.size() + " " + noun + ")", NEUTRAL.of(theme), n));
        }
        String none = unknownColor(theme);
        if (units.containsKey("")) {
            legend.add(new LegendEntry(prefix + ":~none", emptyLabel, none, units.get("")));
        }
        String neutral = NEUTRAL.of(theme);
        return new ColorScheme(
                p -> {
                    String c = classOfPlacement.apply(p);
                    return c.isEmpty() ? none : slot.getOrDefault(c, neutral);
                },
                p -> {
                    String c = classOfPlacement.apply(p);
                    return c.isEmpty() ? prefix + ":~none" : slot.containsKey(c) ? prefix + ":" + c : prefix + ":~other";
                },
                legend,
                !rest.isEmpty() ? "The " + MAX_CLASS_COLORS + " with the most loaded volume have their own colour." : null);
    }

    /** Up to {@code max} bands of equal width over [lo, hi]; fewer when the values allow. */
    public static List<double[]> bands(double lo, double hi, int max) {
        List<double[]> out = new ArrayList<>();
        if (!(hi > lo)) {
            out.add(new double[] {lo, hi});
            return out;
        }
        int n = max;
        for (int i = 0; i < n; i++) {
            out.add(new double[] {lo + ((hi - lo) * i) / n, lo + ((hi - lo) * (i + 1)) / n});
        }
        return out;
    }

    private static int bandIndex(double v, double lo, double hi, int n) {
        return hi > lo ? (int) Math.min(n - 1, Math.max(0, Math.floor(((v - lo) / (hi - lo)) * n))) : 0;
    }

    /** The shade of band {@code i} of {@code n}; null when there is no such band. */
    private static String shade(List<String> ramp, int i, int n) {
        int at = n == 1 ? 3 : (int) Js.round(((double) i / (n - 1)) * (ramp.size() - 1));
        return at < 0 || at >= ramp.size() ? null : ramp.get(at);
    }

    public static ColorScheme colorScheme(List<Map<String, Object>> lines, List<Map<String, Object>> placements, String by, String theme) {
        return colorScheme(lines, placements, by, theme, null);
    }

    /**
     * Colours for one plan. The assignment depends only on the plan (its lines and placements),
     * never on what is currently visible, so hiding a class or stepping through the load never
     * repaints the rest.
     *
     * @param weightText formats a weight in the user's unit (for the weight legend); null: whole kilograms
     */
    public static ColorScheme colorScheme(List<Map<String, Object>> lines, List<Map<String, Object>> placements, String by, String theme,
            DoubleFunction<String> weightText) {
        if ("sku".equals(by)) {
            return byClass(lines, placements, theme, "sku", l -> text(l, "sku").isEmpty() ? text(l, "name") : text(l, "sku"), "No SKU", "SKUs");
        }
        if ("category".equals(by)) {
            return byClass(lines, placements, theme, "cat", l -> text(l, "category"), "No category", "categories");
        }
        if ("destination".equals(by)) {
            return byClass(lines, placements, theme, "dest",
                    l -> !text(l, "destination").isEmpty() ? text(l, "destination")
                            : l.get("delivery_stop") != null ? "Stop " + stop(l.get("delivery_stop")) : "",
                    "No destination", "destinations");
        }
        List<String> ramp = "dark".equals(theme) ? RAMP_DARK : RAMP_LIGHT;

        if ("weight".equals(by)) {
            Set<Integer> used = new HashSet<>();
            for (Map<String, Object> p : placements) {
                used.add(lineIndex(p, lines.size()));
            }
            List<Double> known = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                Double w = Docs.num(lines.get(i), "weight_kg");
                if (w != null && used.contains(i)) {
                    known.add(w);
                }
            }
            String unknownColor = unknownColor(theme);
            DoubleFunction<String> text = weightText != null ? weightText : kg -> Js.str(Js.round(kg)) + " kg";
            if (known.isEmpty()) {
                List<LegendEntry> legend = new ArrayList<>();
                if (!placements.isEmpty()) {
                    legend.add(new LegendEntry("w:unknown", "Weight unknown", unknownColor, placements.size()));
                }
                return new ColorScheme(p -> unknownColor, p -> "w:unknown", legend, null);
            }
            double lo = Collections.min(known);
            double hi = Collections.max(known);
            List<double[]> list = bands(lo, hi, Math.min(ramp.size(), new HashSet<>(known).size()));
            int n = list.size();
            long[] counts = new long[n];
            long unknown = 0;
            for (Map<String, Object> p : placements) {
                Double w = Docs.num(lineOf(lines, p), "weight_kg");
                if (w == null) {
                    unknown++;
                } else {
                    counts[bandIndex(w, lo, hi, n)]++;
                }
            }
            List<LegendEntry> legend = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                double a = list.get(i)[0];
                double b = list.get(i)[1];
                if (counts[i] > 0) {
                    legend.add(new LegendEntry("w:" + i, n == 1 || a == b ? text.apply(a) : text.apply(a) + " – " + text.apply(b), shade(ramp, i, n), counts[i]));
                }
            }
            if (unknown > 0) {
                legend.add(new LegendEntry("w:unknown", "Weight unknown", unknownColor, unknown));
            }
            return new ColorScheme(
                    p -> {
                        Double w = Docs.num(lineOf(lines, p), "weight_kg");
                        return w == null ? unknownColor : shade(ramp, bandIndex(w, lo, hi, n), n);
                    },
                    p -> {
                        Double w = Docs.num(lineOf(lines, p), "weight_kg");
                        return w == null ? "w:unknown" : "w:" + bandIndex(w, lo, hi, n);
                    },
                    legend,
                    "Weight of one unit. Darker is heavier.");
        }

        if ("sequence".equals(by)) {
            int total = placements.size();
            int n = Math.min(ramp.size(), Math.max(1, total));
            int size = Math.max(1, (int) Math.ceil((double) total / n));
            Function<Map<String, Object>, Integer> idx = p -> (int) Math.min(n - 1, Math.floor((Docs.num(p, "step", Double.NaN) - 1) / size));
            List<LegendEntry> legend = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int first = i * size + 1;
                int last = Math.min(total, (i + 1) * size);
                if (first > total) {
                    break;
                }
                legend.add(new LegendEntry("seq:" + i, first == last ? "Step " + first : "Steps " + first + "–" + last, shade(ramp, i, n), last - first + 1));
            }
            return new ColorScheme(p -> shade(ramp, idx.apply(p), n), p -> "seq:" + idx.apply(p), legend, "Lighter loads first, darker loads last.");
        }

        Map<String, Long> counts = new LinkedHashMap<>();
        for (Map<String, Object> p : placements) {
            counts.merge(typeOf(lines, p), 1L, Long::sum);
        }
        List<LegendEntry> legend = new ArrayList<>();
        for (String t : TYPE_ORDER) {
            long count = counts.getOrDefault(t, 0L);
            if (count > 0) {
                legend.add(new LegendEntry("type:" + t, TYPE_LABELS.get(t), TYPE_COLORS.get(t).of(theme), count));
            }
        }
        return new ColorScheme(
                p -> TYPE_COLORS.getOrDefault(typeOf(lines, p), NEUTRAL).of(theme),
                p -> "type:" + typeOf(lines, p),
                legend,
                null);
    }

    private static String stop(Object v) {
        return v instanceof Number n ? Js.str(n.doubleValue()) : String.valueOf(v);
    }

    private static String typeOf(List<Map<String, Object>> lines, Map<String, Object> p) {
        String t = Docs.str(lineOf(lines, p), "freight_type");
        return t == null ? "carton" : t;
    }
}
