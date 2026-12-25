package com.warehousecube.ui.lib;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;
import java.util.regex.Pattern;

/**
 * Units.
 *
 * <p>The application stores every length in centimetres and every weight in kilograms,
 * at full floating-point precision. Units are a matter of display only: switching
 * them never rewrites stored values, and a value typed in one unit comes back as the
 * same digits when it is shown in that unit again.
 *
 * <p>A unit is its key: {@code in, ft, cm, m, mm} for lengths, {@code lb, kg} for weights.
 */
public final class Units {
    private Units() {
    }

    /** A choice with the key that is stored and the label that is shown. */
    public record Option(String key, String label) {
    }

    public static final List<Option> LENGTH_UNITS = List.of(
            new Option("in", "Inches"),
            new Option("ft", "Feet"),
            new Option("cm", "Centimeters"),
            new Option("m", "Meters"),
            new Option("mm", "Millimeters"));
    public static final List<Option> WEIGHT_UNITS = List.of(
            new Option("lb", "Pounds"),
            new Option("kg", "Kilograms"));

    /** Centimetres in one unit. Exact by definition (1 in = 2.54 cm). */
    public static final Map<String, Double> CM_PER = ordered("in", 2.54, "ft", 30.48, "cm", 1.0, "m", 100.0, "mm", 0.1);
    /** Kilograms in one unit. Exact by definition (1 lb = 0.45359237 kg). */
    public static final Map<String, Double> KG_PER = ordered("lb", 0.45359237, "kg", 1.0);

    private static <V> Map<String, V> ordered(Object... kv) {
        Map<String, V> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            @SuppressWarnings("unchecked")
            V v = (V) kv[i + 1];
            m.put((String) kv[i], v);
        }
        return Collections.unmodifiableMap(m);
    }

    public static boolean isImperial(String unit) {
        return "in".equals(unit) || "ft".equals(unit) || "lb".equals(unit);
    }

    public static double fromCm(double cm, String unit) {
        return cm / CM_PER.get(unit);
    }

    public static double toCm(double value, String unit) {
        return value * CM_PER.get(unit);
    }

    public static double fromKg(double kg, String unit) {
        return kg / KG_PER.get(unit);
    }

    public static double toKg(double value, String unit) {
        return value * KG_PER.get(unit);
    }

    /**
     * A number without floating-point noise and without trailing zeros.
     * 47.99999999999999 -> "48", 122.2375 -> "122.2375".
     */
    public static String tidy(double value) {
        return tidy(value, 6);
    }

    public static String tidy(double value, int maxDecimals) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return "";
        }
        String s = Js.toFixed(value, maxDecimals);
        if (s.indexOf('.') < 0) {
            return s;
        }
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '0') {
            end--;
        }
        if (end < s.length() && end > 0 && s.charAt(end - 1) == '.') {
            end--;
        }
        return s.substring(0, end);
    }

    /**
     * The text an input shows for a stored value.
     *
     * <p>If the value is a short decimal in the display unit (48, 47.5, 0.015625) it is shown
     * exactly, so what was typed comes back digit for digit. A value that is not (60 cm seen
     * in inches is 23.6220472...) is shown to three decimals. Showing is never writing: the
     * stored number only changes when the user types a different one.
     */
    private static String inputText(double stored, double shown, DoubleUnaryOperator back) {
        for (int d = 0; d <= 6; d++) {
            double candidate = Js.number(Js.toFixed(shown, d));
            if (Math.abs(back.applyAsDouble(candidate) - stored) <= 1e-9 * Math.max(1, Math.abs(stored))) {
                return tidy(candidate, d);
            }
        }
        return tidy(shown, 3);
    }

    public static String lengthInput(Double cm, String unit) {
        return cm == null ? "" : inputText(cm, fromCm(cm, unit), v -> toCm(v, unit));
    }

    public static String weightInput(Double kg, String unit) {
        return kg == null ? "" : inputText(kg, fromKg(kg, unit), v -> toKg(v, unit));
    }

    private static final Pattern SPACES = Pattern.compile(Js.WS + "+");
    private static final Pattern NUMBER = Pattern.compile("^[+-]?(\\d+\\.?\\d*|\\.\\d+)(e[+-]?\\d+)?$", Pattern.CASE_INSENSITIVE);

    /** Reads what a person types: "1,5", "1.5", " 48 ". Returns null for anything else. */
    public static Double parseNumber(String text) {
        String s = SPACES.matcher(Js.trim(text)).replaceAll("");
        if (s.isEmpty()) {
            return null;
        }
        String t = s;
        if (s.indexOf(',') >= 0 && s.indexOf('.') >= 0) {
            t = s.lastIndexOf(',') > s.lastIndexOf('.') ? firstComma(s.replace(".", "")) : s.replace(",", "");
        } else if (s.indexOf(',') >= 0) {
            t = firstComma(s);
        }
        if (!NUMBER.matcher(t).matches()) {
            return null;
        }
        double v = Double.parseDouble(t);
        return Double.isNaN(v) || Double.isInfinite(v) ? null : Double.valueOf(v);
    }

    private static String firstComma(String s) {
        int i = s.indexOf(',');
        return i < 0 ? s : s.substring(0, i) + "." + s.substring(i + 1);
    }

    private static final Map<String, Integer> LENGTH_DECIMALS = ordered("in", 1, "ft", 2, "cm", 1, "m", 2, "mm", 0);
    private static final Map<String, Integer> WEIGHT_DECIMALS = ordered("lb", 0, "kg", 1);

    private static String grouped(double value, int decimals) {
        return Js.grouped(value, decimals);
    }

    private static boolean missing(Double v) {
        return v == null || v.isNaN() || v.isInfinite();
    }

    /** A length for reading: rounded for the eye, with its unit. */
    public static String formatLength(Double cm, String unit) {
        return formatLength(cm, unit, true, null);
    }

    /** A length for reading; {@code withUnit} false leaves the unit out, {@code decimals} null means the unit's usual number. */
    public static String formatLength(Double cm, String unit, boolean withUnit, Integer decimals) {
        if (missing(cm)) {
            return "–";
        }
        String text = grouped(fromCm(cm, unit), decimals != null ? decimals : LENGTH_DECIMALS.get(unit));
        return withUnit ? text + " " + unit : text;
    }

    public static String formatWeight(Double kg, String unit) {
        return formatWeight(kg, unit, true, null);
    }

    public static String formatWeight(Double kg, String unit, boolean withUnit, Integer decimals) {
        if (missing(kg)) {
            return "–";
        }
        String text = grouped(fromKg(kg, unit), decimals != null ? decimals : WEIGHT_DECIMALS.get(unit));
        return withUnit ? text + " " + unit : text;
    }

    /** "48 × 40 × 52 in". A size that is not complete is said to be so; nothing is filled in. */
    public static String formatDims(Double l, Double w, Double h, String unit) {
        if (l == null || w == null || h == null) {
            return "size not known";
        }
        int d = LENGTH_DECIMALS.get(unit);
        return grouped(fromCm(l, unit), d) + " × " + grouped(fromCm(w, unit), d) + " × " + grouped(fromCm(h, unit), d) + " " + unit;
    }

    private static final double M3_PER_FT3 = 0.028316846592;
    private static final double M2_PER_FT2 = 0.09290304;

    /** Volume from cubic metres: cubic feet with imperial lengths, cubic metres otherwise. */
    public static String formatVolume(Double m3, String unit) {
        return formatVolume(m3, unit, true);
    }

    public static String formatVolume(Double m3, String unit, boolean withUnit) {
        if (missing(m3)) {
            return "–";
        }
        boolean imperial = isImperial(unit);
        double value = imperial ? m3 / M3_PER_FT3 : m3;
        String text = grouped(value, value >= 100 ? 0 : 1);
        return withUnit ? text + " " + (imperial ? "ft³" : "m³") : text;
    }

    public static String volumeUnit(String unit) {
        return isImperial(unit) ? "ft³" : "m³";
    }

    /** Floor loading: kg/m² stored; lb/ft² with imperial weights. */
    public static String floorLoadUnit(String unit) {
        return "lb".equals(unit) ? "lb/ft²" : "kg/m²";
    }

    public static double fromKgM2(double v, String unit) {
        return "lb".equals(unit) ? (v / KG_PER.get("lb")) * M2_PER_FT2 : v;
    }

    public static double toKgM2(double v, String unit) {
        return "lb".equals(unit) ? (v * KG_PER.get("lb")) / M2_PER_FT2 : v;
    }

    public static String formatFloorLoad(Double kgM2, String unit) {
        if (missing(kgM2)) {
            return "–";
        }
        return grouped(fromKgM2(kgM2, unit), 0) + " " + floorLoadUnit(unit);
    }

    /** The unit system the export and template methods understand. */
    public static String unitSystem(String unit) {
        return isImperial(unit) ? "imperial" : "metric";
    }

    /** The unit to offer for a file import when the user's display unit is not a file unit. */
    public static String importLengthUnit(String unit) {
        return unit;
    }
}
