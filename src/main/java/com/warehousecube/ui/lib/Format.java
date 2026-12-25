package com.warehousecube.ui.lib;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Numbers, dates and durations for reading. */
public final class Format {
    private Format() {
    }

    private static boolean missing(Number v) {
        return v == null || Double.isNaN(v.doubleValue()) || Double.isInfinite(v.doubleValue());
    }

    public static String percent(Double value) {
        return percent(value, 0);
    }

    public static String percent(Double value, int decimals) {
        if (missing(value)) {
            return "–";
        }
        return Js.toFixed(value * 100, decimals) + "%";
    }

    public static String count(Number value) {
        if (missing(value)) {
            return "–";
        }
        return Js.grouped(value.doubleValue(), 0);
    }

    public static String plural(double n, String one) {
        return plural(n, one, one + "s");
    }

    public static String plural(double n, String one, String many) {
        return count(n) + " " + (n == 1 ? one : many);
    }

    /** A moment as "Dec 25, 4:19 PM" in the local time zone; empty when there is none or it cannot be read. */
    public static String dateTime(String iso) {
        if (iso == null || iso.isEmpty()) {
            return "";
        }
        ZonedDateTime at = read(iso.trim());
        if (at == null) {
            return "";
        }
        Locale locale = Locale.getDefault(Locale.Category.FORMAT);
        if ("en".equals(locale.getLanguage())) {
            return DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US).format(at);
        }
        return DateTimeFormatter.ofPattern("d MMM, HH:mm", locale).format(at);
    }

    private static ZonedDateTime read(String iso) {
        ZoneId zone = ZoneId.systemDefault();
        try {
            return OffsetDateTime.parse(iso).atZoneSameInstant(zone);
        } catch (DateTimeParseException e) {
            // not a moment with an offset
        }
        try {
            return Instant.parse(iso).atZone(zone);
        } catch (DateTimeParseException e) {
            // not a moment in UTC
        }
        try {
            return LocalDateTime.parse(iso).atZone(zone);
        } catch (DateTimeParseException e) {
            // not a local date and time
        }
        try {
            return LocalDate.parse(iso).atStartOfDay(ZoneOffset.UTC).withZoneSameInstant(zone);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** "4.2 s", "1 min 12 s" */
    public static String seconds(Double value) {
        if (missing(value)) {
            return "–";
        }
        double v = value;
        if (v < 60) {
            return (v < 10 ? Js.toFixed(v, 1) : Js.str(Js.round(v))) + " s";
        }
        return Js.str(Math.floor(v / 60)) + " min " + Js.str(Js.round(v % 60)) + " s";
    }

    public static final Map<String, String> TURN_LABEL = ordered(
            "none", "As entered",
            "spun", "Quarter turn on the floor",
            "side", "Laid on its side",
            "end", "Stood on its end");

    public static final Map<String, String> ROTATION_LABEL = ordered(
            "any", "Any way",
            "upright", "This side up",
            "fixed", "Do not turn");

    private static Map<String, String> ordered(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return Collections.unmodifiableMap(m);
    }
}
