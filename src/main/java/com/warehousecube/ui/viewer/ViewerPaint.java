package com.warehousecube.ui.viewer;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Colours given by the caller instead of the colouring the user picked: pallets by their
 * status, for example. With a paint the view hides its "Colour by" choice and shows a fixed
 * legend with {@link #title} above {@link #legend}.
 *
 * @param title   the heading of the legend
 * @param colorOf the colour of a placed unit, as {@code #rrggbb}
 * @param glass   which units are drawn see-through (a forecast, not something that stands
 *                there); null when none are
 * @param legend  the entries of the legend, in order
 */
public record ViewerPaint(String title, Function<Map<String, Object>, String> colorOf, Predicate<Map<String, Object>> glass, List<Entry> legend) {

    /** One line of the legend: words and a colour; {@code glass} shows the swatch at half strength. */
    public record Entry(String label, String color, boolean glass) {
        public Entry(String label, String color) {
            this(label, color, false);
        }
    }

    public ViewerPaint(String title, Function<Map<String, Object>, String> colorOf, List<Entry> legend) {
        this(title, colorOf, null, legend);
    }
}
