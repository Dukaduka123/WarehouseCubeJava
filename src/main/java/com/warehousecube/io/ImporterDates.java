package com.warehousecube.io;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dates, times of day and durations as workbooks store them (a serial number of days, or ISO 8601
 * text), and the text each is shown as: {@code 2024-01-15 00:00:00}, {@code 13:30:00},
 * {@code 2024-01-15}, {@code 1 day, 2:00:00}.
 */
final class ImporterDates {
    private ImporterDates() {
    }

    /** The value is outside what a date or a duration can hold. */
    static final class OutOfRange extends RuntimeException {
        private static final long serialVersionUID = 1L;

        OutOfRange(String message) {
            super(message, null, false, false);
        }
    }

    private static final long SECS_PER_DAY = 86400;
    private static final BigInteger US_PER_SECOND = BigInteger.valueOf(1_000_000L);
    private static final BigInteger US_PER_DAY = BigInteger.valueOf(86_400_000_000L);
    private static final long MAX_DELTA_DAYS = 999_999_999L;

    /** A duration: whole days, seconds within the day and microseconds within the second (both never negative). */
    record Span(long days, long seconds, long micros) {
        /** {@code 1 day, 2:03:04.500000}; the days are left out when there are none. */
        String text() {
            long mm = seconds / 60;
            long ss = seconds % 60;
            long hh = mm / 60;
            mm = mm % 60;
            String s = String.format(Locale.ROOT, "%d:%02d:%02d", hh, mm, ss);
            if (days != 0) {
                s = days + " day" + (Math.abs(days) != 1 ? "s" : "") + ", " + s;
            }
            if (micros != 0) {
                s += String.format(Locale.ROOT, ".%06d", micros);
            }
            return s;
        }

        BigInteger totalMicros() {
            return BigInteger.valueOf(days).multiply(US_PER_DAY)
                    .add(BigInteger.valueOf(seconds * 1_000_000L + micros));
        }
    }

    private static Span span(BigInteger micros) {
        BigInteger[] sm = floorDivMod(micros, US_PER_SECOND);
        BigInteger[] ds = floorDivMod(sm[0], BigInteger.valueOf(SECS_PER_DAY));
        if (ds[0].abs().compareTo(BigInteger.valueOf(MAX_DELTA_DAYS)) > 0) {
            throw new OutOfRange("days=" + ds[0] + "; must have magnitude <= 999999999");
        }
        return new Span(ds[0].longValueExact(), ds[1].longValueExact(), sm[1].longValueExact());
    }

    private static BigInteger[] floorDivMod(BigInteger a, BigInteger b) {
        BigInteger[] qr = a.divideAndRemainder(b);
        if (qr[1].signum() != 0 && (qr[1].signum() != b.signum())) {
            qr[0] = qr[0].subtract(BigInteger.ONE);
            qr[1] = qr[1].add(b);
        }
        return qr;
    }

    /** Sums parts given as numbers of some unit into whole microseconds, rounding half to even once at the end. */
    private static final class Accumulator {
        private BigInteger micros = BigInteger.ZERO;
        private double leftover;

        void add(double value, long microsPerUnit) {
            if (Double.isNaN(value)) {
                throw new IllegalArgumentException("cannot convert float NaN to integer");
            }
            if (Double.isInfinite(value)) {
                throw new OutOfRange("cannot convert float infinity to integer");
            }
            double whole = value < 0 ? Math.ceil(value) : Math.floor(value);
            double fraction = value - whole;
            micros = micros.add(new BigDecimal(whole).toBigIntegerExact().multiply(BigInteger.valueOf(microsPerUnit)));
            if (fraction == 0.0) {
                return;
            }
            double part = fraction * (double) microsPerUnit;
            double partWhole = part < 0 ? Math.ceil(part) : Math.floor(part);
            micros = micros.add(new BigDecimal(partWhole).toBigIntegerExact());
            leftover += part - partWhole;
        }

        void add(BigInteger value, long microsPerUnit) {
            micros = micros.add(value.multiply(BigInteger.valueOf(microsPerUnit)));
        }

        Span finish() {
            if (leftover != 0.0) {
                double whole = awayFromZero(leftover);
                if (Math.abs(whole - leftover) == 0.5) {
                    // exactly half way: to the even microsecond
                    double odd = micros.testBit(0) ? 1.0 : 0.0;
                    whole = 2.0 * awayFromZero((leftover + odd) * 0.5) - odd;
                }
                micros = micros.add(new BigDecimal(whole).toBigIntegerExact());
            }
            return span(micros);
        }

        private static double awayFromZero(double x) {
            return x < 0 ? -Math.floor(-x + 0.5) : Math.floor(x + 0.5);
        }
    }

    // ------------------------------------------------------------------ serial numbers
    /**
     * The text of a cell that holds a serial number and is formatted as a duration. Durations
     * are rounded to the millisecond.
     */
    static String duration(Number value) {
        Accumulator a = new Accumulator();
        if (value instanceof BigInteger whole) {
            a.add(whole, 86_400_000_000L);
        } else {
            a.add(value.doubleValue(), 86_400_000_000L);
        }
        Span td = a.finish();
        if (td.micros() != 0) {
            // round to millisecond precision
            double totalSeconds = new BigDecimal(td.totalMicros()).movePointLeft(6).doubleValue();
            Accumulator b = new Accumulator();
            b.add(Math.floor(totalSeconds), 1_000_000L);
            b.add(BigInteger.valueOf(roundToThousands(td.micros())), 1L);
            td = b.finish();
        }
        return td.text();
    }

    /** A whole number rounded to the nearest thousand, half way to the even thousand. */
    private static long roundToThousands(long n) {
        long q = Math.floorDiv(n, 1000L);
        long r = Math.floorMod(n, 1000L);
        if (r > 500 || (r == 500 && (q & 1) == 1)) {
            q++;
        }
        return q * 1000L;
    }

    /**
     * The text of a cell that holds a serial number and is formatted as a date or time: a time of
     * day for values from 0 up to 1, else a date with its time. Times are rounded to the
     * millisecond. In the 1900 system the serial numbers below 60 are one day off (the year 1900
     * is counted as a leap year there).
     */
    static String dateTime(Number value, boolean epoch1904) {
        double day;
        double fraction;
        double v;
        if (value instanceof BigInteger whole) {
            if (whole.abs().compareTo(BigInteger.valueOf(MAX_DELTA_DAYS)) > 0) {
                throw new OutOfRange("days=" + whole + "; must have magnitude <= 999999999");
            }
            v = whole.doubleValue();
            day = v;
            fraction = 0.0;
        } else {
            v = value.doubleValue();
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                throw new IllegalArgumentException("cannot convert float NaN to integer");
            }
            // floor division by 1 and its remainder
            double mod = v % 1.0;
            double div = v - mod;
            if (mod != 0.0) {
                if (mod < 0) {
                    mod += 1.0;
                    div -= 1.0;
                }
            } else {
                mod = 0.0;
            }
            double floordiv;
            if (div != 0.0) {
                floordiv = Math.floor(div);
                if (div - floordiv > 0.5) {
                    floordiv += 1.0;
                }
            } else {
                floordiv = Math.copySign(0.0, v);
            }
            day = floordiv;
            fraction = mod;
        }
        long ms = (long) Math.rint(fraction * SECS_PER_DAY * 1000);
        long diffDays = Math.floorDiv(ms, 86_400_000L);
        long restMs = Math.floorMod(ms, 86_400_000L);
        long seconds = restMs / 1000;
        long micros = (restMs % 1000) * 1000;
        if (0 <= v && v < 1 && diffDays == 0) {
            return timeText(seconds / 3600, (seconds / 60) % 60, seconds % 60, micros);
        }
        if (0 < v && v < 60 && !epoch1904) {
            day += 1;
        }
        if (Math.abs(day) > MAX_DELTA_DAYS) {
            throw new OutOfRange("days=" + day + "; must have magnitude <= 999999999");
        }
        LocalDateTime epoch = epoch1904 ? LocalDateTime.of(1904, 1, 1, 0, 0) : LocalDateTime.of(1899, 12, 30, 0, 0);
        LocalDateTime at;
        try {
            at = epoch.plusDays((long) day).plusDays(diffDays).plusSeconds(seconds).plusNanos(micros * 1000);
        } catch (DateTimeException | ArithmeticException e) {
            throw new OutOfRange("date value out of range");
        }
        if (at.getYear() < 1 || at.getYear() > 9999) {
            throw new OutOfRange("date value out of range");
        }
        return dateTimeText(at.getYear(), at.getMonthValue(), at.getDayOfMonth(), at.getHour(), at.getMinute(),
                at.getSecond(), at.getNano() / 1000);
    }

    private static String timeText(long hour, long minute, long second, long micros) {
        String s = String.format(Locale.ROOT, "%02d:%02d:%02d", hour, minute, second);
        return micros != 0 ? s + String.format(Locale.ROOT, ".%06d", micros) : s;
    }

    private static String dateText(long year, long month, long day) {
        return String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, day);
    }

    private static String dateTimeText(long year, long month, long day, long hour, long minute, long second,
            long micros) {
        return dateText(year, month, day) + " " + timeText(hour, minute, second, micros);
    }

    // ------------------------------------------------------------------ ISO 8601 text
    private static final Pattern ISO = Pattern.compile(
            "(?<date>(?<year>\\d{4})-(?<month>\\d{2})-(?<day>\\d{2}))?T?"
            + "(?<time>(?<hour>\\d{2}):(?<minute>\\d{2})(:(?<second>\\d{2})(?<microsecond>\\.\\d{1,3})?)?)?Z?");
    private static final Pattern ISO_DURATION = Pattern.compile(
            "PT((?<hours>\\d+)H)?((?<minutes>\\d+)M)?((?<seconds>\\d+(\\.\\d{1,3})?)S)?");

    private static long part(Matcher m, String name) {
        String g = m.group(name);
        return g == null || g.isEmpty() ? 0 : Long.parseLong(g);
    }

    private static boolean any(Matcher m) {
        for (int i = 1; i <= m.groupCount(); i++) {
            String g = m.group(i);
            if (g != null && !g.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The text of a cell that holds a date, a time, both, or a duration ({@code PT1H30M}) in
     * ISO 8601 form. Throws {@link IllegalArgumentException} for anything else.
     */
    static String iso(String text) {
        Matcher m = ISO.matcher(text);
        if (m.lookingAt() && any(m)) {
            long micros = 0;
            String fractionText = m.group("microsecond");
            if (fractionText != null && !fractionText.isEmpty()) {
                micros = (long) (Double.parseDouble(fractionText) * 1_000_000);
            }
            String date = m.group("date");
            String time = m.group("time");
            long hour = part(m, "hour");
            long minute = part(m, "minute");
            long second = part(m, "second");
            if (date == null || date.isEmpty()) {
                if (hour > 23) {
                    throw new IllegalArgumentException("hour must be in 0..23");
                }
                if (minute > 59) {
                    throw new IllegalArgumentException("minute must be in 0..59");
                }
                if (second > 59) {
                    throw new IllegalArgumentException("second must be in 0..59");
                }
                return timeText(hour, minute, second, micros);
            }
            long year = part(m, "year");
            long month = part(m, "month");
            long day = part(m, "day");
            if (year < 1) {
                throw new IllegalArgumentException("year " + year + " is out of range");
            }
            if (month < 1 || month > 12) {
                throw new IllegalArgumentException("month must be in 1..12");
            }
            if (day < 1 || day > LocalDate.of((int) year, (int) month, 1).lengthOfMonth()) {
                throw new IllegalArgumentException("day is out of range for month");
            }
            if (time == null || time.isEmpty()) {
                return dateText(year, month, day);
            }
            if (hour > 23) {
                throw new IllegalArgumentException("hour must be in 0..23");
            }
            if (minute > 59) {
                throw new IllegalArgumentException("minute must be in 0..59");
            }
            if (second > 59) {
                throw new IllegalArgumentException("second must be in 0..59");
            }
            return dateTimeText(year, month, day, hour, minute, second, micros);
        }
        m = ISO_DURATION.matcher(text);
        if (m.lookingAt() && any(m)) {
            Accumulator a = new Accumulator();
            String hours = m.group("hours");
            String minutes = m.group("minutes");
            String seconds = m.group("seconds");
            // seconds first, then minutes, then hours: the order in which the parts are summed
            if (seconds != null && !seconds.isEmpty()) {
                a.add(Double.parseDouble(seconds), 1_000_000L);
            }
            if (minutes != null && !minutes.isEmpty()) {
                a.add(Double.parseDouble(minutes), 60_000_000L);
            }
            if (hours != null && !hours.isEmpty()) {
                a.add(Double.parseDouble(hours), 3_600_000_000L);
            }
            return a.finish().text();
        }
        throw new IllegalArgumentException("Invalid datetime value " + text);
    }
}
