package com.warehousecube.ui.wh;

import java.util.HashMap;
import java.util.Map;
import javafx.scene.text.Font;
import javafx.scene.text.Text;

/**
 * The width a line of text takes in one of the interface's fonts, for tables that size their
 * columns to what is in them without drawing every row. Interface thread only.
 */
public final class TextMeasure {
    private static final Text PROBE = new Text();
    private static final Map<String, Font> FONTS = new HashMap<>();
    private static final Map<String, Map<String, Double>> WIDTHS = new HashMap<>();
    private static final int KEEP = 20000;

    private TextMeasure() {
    }

    /** The width of the text in pixels, in the font family (a {@code Theme.FONT*} name) at the size. */
    public static double width(String text, String family, double size) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        String key = family + "|" + size;
        Map<String, Double> known = WIDTHS.computeIfAbsent(key, k -> new HashMap<>());
        Double had = known.get(text);
        if (had != null) {
            return had;
        }
        PROBE.setFont(FONTS.computeIfAbsent(key, k -> Font.font(family, size)));
        PROBE.setText(text);
        double w = Math.ceil(PROBE.getLayoutBounds().getWidth());
        if (known.size() >= KEEP) {
            known.clear();
        }
        known.put(text, w);
        return w;
    }
}
