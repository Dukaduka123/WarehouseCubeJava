import Foundation

// What the program needs of `java.time`, in plain whole-number arithmetic: the calendar is the
// Gregorian one for every year (as in Java), and nothing here depends on the language, the region
// or the time zone of the device.

/** Java's `DateTimeException`: a date or time that does not exist, or lies outside what can be held. */
open class DateTimeException: JException {
}

/**
 * Java's `LocalDateTime`: a date with a time of day, without a time zone. For Java's `Instant` and
 * `OffsetDateTime` in universal time use the same type, holding the universal time.
 */
public struct JLocalDateTime: Hashable {
    public let year: Int
    /** 1 to 12: Java's `getMonthValue()`. */
    public let month: Int
    /** 1 to 31: Java's `getDayOfMonth()`. */
    public let day: Int
    public let hour: Int
    public let minute: Int
    public let second: Int
    public let nano: Int

    private static let MAX_YEAR = 999_999_999
    private static let MIN_EPOCH_DAY = -365_243_219_162
    private static let MAX_EPOCH_DAY = 365_241_780_471
    private static let SECONDS_PER_DAY = 86_400
    private static let NANOS_PER_SECOND = 1_000_000_000
    private static let NANOS_PER_DAY = 86_400_000_000_000
    /** The days from the year 0 to 1970-01-01. */
    private static let DAYS_0000_TO_1970 = 719_528
    private static let MONTH_NAMES: JList<String> = JList<String>.of("JANUARY", "FEBRUARY", "MARCH", "APRIL", "MAY",
            "JUNE", "JULY", "AUGUST", "SEPTEMBER", "OCTOBER", "NOVEMBER", "DECEMBER")

    /** Without any check: private, so that no date that does not exist can be made from outside. */
    private init(_ year: Int, _ month: Int, _ day: Int, _ hour: Int, _ minute: Int, _ second: Int, _ nano: Int) {
        self.year = year
        self.month = month
        self.day = day
        self.hour = hour
        self.minute = minute
        self.second = second
        self.nano = nano
    }

    // ------------------------------------------------------------------ making one
    public static func of(_ year: Int, _ month: Int, _ day: Int, _ hour: Int, _ minute: Int) throws -> JLocalDateTime {
        return try of(year, month, day, hour, minute, 0, 0)
    }

    public static func of(_ year: Int, _ month: Int, _ day: Int, _ hour: Int, _ minute: Int,
            _ second: Int) throws -> JLocalDateTime {
        return try of(year, month, day, hour, minute, second, 0)
    }

    /** Throws `DateTimeException` for a date or time that does not exist. */
    public static func of(_ year: Int, _ month: Int, _ day: Int, _ hour: Int, _ minute: Int, _ second: Int,
            _ nano: Int) throws -> JLocalDateTime {
        try check("Year", year, -MAX_YEAR, MAX_YEAR, nil)
        try check("MonthOfYear", month, 1, 12, nil)
        try check("DayOfMonth", day, 1, 31, "1 - 28/31")
        if day > lengthOfMonth(year, month) {
            if day == 29 {
                throw DateTimeException("Invalid date 'February 29' as '" + String(year) + "' is not a leap year")
            }
            throw DateTimeException("Invalid date '" + MONTH_NAMES[month - 1] + " " + String(day) + "'")
        }
        try check("HourOfDay", hour, 0, 23, nil)
        try check("MinuteOfHour", minute, 0, 59, nil)
        try check("SecondOfMinute", second, 0, 59, nil)
        try check("NanoOfSecond", nano, 0, NANOS_PER_SECOND - 1, nil)
        return JLocalDateTime(year, month, day, hour, minute, second, nano)
    }

    private static func check(_ field: String, _ value: Int, _ low: Int, _ high: Int, _ range: String?) throws {
        if value < low || value > high {
            let valid: String = range ?? (String(low) + " - " + String(high))
            throw DateTimeException("Invalid value for " + field + " (valid values " + valid + "): " + String(value))
        }
    }

    /** Java's `ofEpochSecond(second, nano, ZoneOffset.UTC)`: from the seconds since 1970-01-01T00:00 universal time. */
    public static func fromEpochSecond(_ epochSecond: Int, _ nano: Int) throws -> JLocalDateTime {
        try check("NanoOfSecond", nano, 0, NANOS_PER_SECOND - 1, nil)
        let epochDay: Int = jFloorDiv(epochSecond, SECONDS_PER_DAY)
        let secondOfDay: Int = jFloorMod(epochSecond, SECONDS_PER_DAY)
        return try at(epochDay, secondOfDay, nano)
    }

    public static func fromEpochSecond(_ epochSecond: Int) throws -> JLocalDateTime {
        return try fromEpochSecond(epochSecond, 0)
    }

    /** The date of a day counted from 1970-01-01 (Java's `LocalDate.ofEpochDay`), with a time of day. */
    private static func at(_ epochDay: Int, _ secondOfDay: Int, _ nano: Int) throws -> JLocalDateTime {
        try check("EpochDay", epochDay, MIN_EPOCH_DAY, MAX_EPOCH_DAY, nil)
        var zeroDay = epochDay + DAYS_0000_TO_1970
        // counted from 0000-03-01, so that a leap day is the last day of a year
        zeroDay -= 60
        var adjust = 0
        if zeroDay < 0 {
            // whole cycles of 400 years, to make the count positive
            let adjustCycles = (zeroDay + 1) / 146_097 - 1
            adjust = adjustCycles * 400
            zeroDay += -adjustCycles * 146_097
        }
        var yearEst = (400 * zeroDay + 591) / 146_097
        var doyEst = zeroDay - daysOfYears(yearEst)
        if doyEst < 0 {
            // the estimate was one year too far
            yearEst -= 1
            doyEst = zeroDay - daysOfYears(yearEst)
        }
        yearEst += adjust
        let marchMonth0 = (doyEst * 5 + 2) / 153
        var month = marchMonth0 + 3
        if month > 12 {
            month -= 12
            yearEst += 1
        }
        let day = doyEst - (marchMonth0 * 306 + 5) / 10 + 1
        let hour = secondOfDay / 3600
        let minute = (secondOfDay / 60) % 60
        return JLocalDateTime(yearEst, month, day, hour, minute, secondOfDay % 60, nano)
    }

    private static func daysOfYears(_ years: Int) -> Int {
        return 365 * years + years / 4 - years / 100 + years / 400
    }

    // ------------------------------------------------------------------ the calendar
    /** Java's `Year.isLeap`. */
    public static func isLeapYear(_ year: Int) -> Bool {
        return year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
    }

    /** Java's `LocalDate.of(year, month, 1).lengthOfMonth()`; the month must be 1 to 12. */
    public static func lengthOfMonth(_ year: Int, _ month: Int) -> Int {
        switch month {
        case 2:
            return isLeapYear(year) ? 29 : 28
        case 4, 6, 9, 11:
            return 30
        default:
            return 31
        }
    }

    /** Days since 1970-01-01: Java's `toLocalDate().toEpochDay()`. */
    public func toEpochDay() -> Int {
        let y = year
        let m = month
        var total = 365 * y
        if y >= 0 {
            total += (y + 3) / 4 - (y + 99) / 100 + (y + 399) / 400
        } else {
            total -= y / -4 - y / -100 + y / -400
        }
        total += (367 * m - 362) / 12
        total += day - 1
        if m > 2 {
            total -= 1
            if !JLocalDateTime.isLeapYear(y) {
                total -= 1
            }
        }
        return total - JLocalDateTime.DAYS_0000_TO_1970
    }

    private func secondOfDay() -> Int {
        return hour * 3600 + minute * 60 + second
    }

    /** Java's `toEpochSecond(ZoneOffset.UTC)`: the seconds since 1970-01-01T00:00, this being universal time. */
    public func toEpochSecond() -> Int {
        return toEpochDay() * JLocalDateTime.SECONDS_PER_DAY + secondOfDay()
    }

    // ------------------------------------------------------------------ arithmetic
    /** Throws `DateTimeException` or `ArithmeticException` when the result lies outside what can be held. */
    public func plusDays(_ days: Int) throws -> JLocalDateTime {
        if days == 0 {
            return self
        }
        let (epochDay, overflow) = toEpochDay().addingReportingOverflow(days)
        if overflow {
            throw ArithmeticException("long overflow")
        }
        return try JLocalDateTime.at(epochDay, secondOfDay(), nano)
    }

    public func plusSeconds(_ seconds: Int) throws -> JLocalDateTime {
        if seconds == 0 {
            return self
        }
        let perDay = JLocalDateTime.SECONDS_PER_DAY
        let sum: Int = seconds % perDay + secondOfDay()
        let days: Int = seconds / perDay + jFloorDiv(sum, perDay)
        return try JLocalDateTime.at(toEpochDay() + days, jFloorMod(sum, perDay), nano)
    }

    public func plusNanos(_ nanos: Int) throws -> JLocalDateTime {
        if nanos == 0 {
            return self
        }
        let perDay = JLocalDateTime.NANOS_PER_DAY
        let perSecond = JLocalDateTime.NANOS_PER_SECOND
        let nanoOfDay: Int = secondOfDay() * perSecond + nano
        let sum: Int = nanos % perDay + nanoOfDay
        let days: Int = nanos / perDay + jFloorDiv(sum, perDay)
        let rest: Int = jFloorMod(sum, perDay)
        return try JLocalDateTime.at(toEpochDay() + days, rest / perSecond, rest % perSecond)
    }

    /** Java's `truncatedTo(ChronoUnit.SECONDS)`. */
    public func truncatedToSeconds() -> JLocalDateTime {
        return JLocalDateTime(year, month, day, hour, minute, second, 0)
    }

    // ------------------------------------------------------------------ text
    /**
     * Java's `toString()`: `2026-01-31T12:00`, `2026-01-31T12:00:05`, `2026-01-31T12:00:05.120`; the
     * seconds are left out when they and the fraction are 0, the fraction has 3, 6 or 9 digits.
     */
    public func toString() -> String {
        var s: String
        if abs(year) < 1000 {
            s = (year < 0 ? "-" : "") + jPad(abs(year), 4)
        } else {
            s = (year > 9999 ? "+" : "") + String(year)
        }
        s += "-" + jPad(month, 2) + "-" + jPad(day, 2)
        s += "T" + jPad(hour, 2) + ":" + jPad(minute, 2)
        if second > 0 || nano > 0 {
            s += ":" + jPad(second, 2)
            if nano > 0 {
                if nano % 1_000_000 == 0 {
                    s += "." + jPad(nano / 1_000_000, 3)
                } else if nano % 1000 == 0 {
                    s += "." + jPad(nano / 1000, 6)
                } else {
                    s += "." + jPad(nano, 9)
                }
            }
        }
        return s
    }
}
