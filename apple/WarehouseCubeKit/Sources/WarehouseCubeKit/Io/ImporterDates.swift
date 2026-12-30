import Foundation

// PORT: helper. Java's `BigInteger`, as far as the dates and durations need it: a cell can hold a
// number far beyond 64 bits, and the message of the refusal names the days it stands for.
/** A whole number of any size: its sign, and its magnitude in groups of six decimal digits, the lowest first. */
private struct BigWhole {
    private static let BASE = 1_000_000
    private var negative = false
    /** No group of zeros at the top; empty for 0. */
    private var groups: [Int] = []

    init(_ v: Int) {
        negative = v < 0
        var rest: UInt = v.magnitude
        while rest > 0 {
            groups.append(Int(rest % 1_000_000))
            rest /= 1_000_000
        }
    }

    /** From decimal digits, with a sign before them or none. */
    init(text: String) {
        var digits: [Int] = []
        for c in text.utf8 {
            if c == 45 {                                     // '-'
                negative = true
            } else if c >= 48 && c <= 57 {
                digits.append(Int(c) - 48)
            }
        }
        var end = digits.count
        while end > 0 {
            var group = 0
            for k in Swift.max(0, end - 6)..<end {
                group = group * 10 + digits[k]
            }
            groups.append(group)
            end -= 6
        }
        tidy()
    }

    /** Java's `new BigDecimal(x).toBigIntegerExact()`, for a finite double without a fraction. */
    init(whole x: Double) {
        self.init(text: (x < 0 ? "-" : "") + JDecimal(x).setScale(0, .halfEven).plain())
    }

    private mutating func tidy() {
        while let top = groups.last, top == 0 {
            groups.removeLast()
        }
        if groups.isEmpty {
            negative = false
        }
    }

    /** Times a number that is not negative and at most 90 000 000 000 (so that a group stays within 64 bits). */
    func multiply(_ f: Int) -> BigWhole {
        var out = self
        var carry = 0
        for i in 0..<out.groups.count {
            let v: Int = out.groups[i] * f + carry
            out.groups[i] = v % BigWhole.BASE
            carry = v / BigWhole.BASE
        }
        while carry > 0 {
            out.groups.append(carry % BigWhole.BASE)
            carry /= BigWhole.BASE
        }
        out.tidy()
        return out
    }

    func add(_ other: BigWhole) -> BigWhole {
        if negative == other.negative {
            var out = self
            var carry = 0
            for i in 0..<Swift.max(groups.count, other.groups.count) {
                let v: Int = group(i) + other.group(i) + carry
                if i < out.groups.count {
                    out.groups[i] = v % BigWhole.BASE
                } else {
                    out.groups.append(v % BigWhole.BASE)
                }
                carry = v / BigWhole.BASE
            }
            if carry > 0 {
                out.groups.append(carry)
            }
            return out
        }
        // different signs: the smaller magnitude is taken from the larger
        let selfLarger: Bool = compareMagnitude(other) >= 0
        var out = selfLarger ? self : other
        let less = selfLarger ? other : self
        var borrow = 0
        for i in 0..<out.groups.count {
            var v: Int = out.groups[i] - less.group(i) - borrow
            borrow = 0
            if v < 0 {
                v += BigWhole.BASE
                borrow = 1
            }
            out.groups[i] = v
        }
        out.tidy()
        return out
    }

    private func group(_ i: Int) -> Int {
        return i < groups.count ? groups[i] : 0
    }

    private func compareMagnitude(_ other: BigWhole) -> Int {
        if groups.count != other.groups.count {
            return groups.count < other.groups.count ? -1 : 1
        }
        var i = groups.count - 1
        while i >= 0 {
            if groups[i] != other.groups[i] {
                return groups[i] < other.groups[i] ? -1 : 1
            }
            i -= 1
        }
        return 0
    }

    /** `abs().compareTo(limit) > 0`. */
    func isBeyond(_ limit: Int) -> Bool {
        return compareMagnitude(BigWhole(limit)) > 0
    }

    /** Division rounded toward minus infinity, and its remainder, by a positive number of at most 1 000 000. */
    func floorDivMod(_ b: Int) -> (quotient: BigWhole, remainder: Int) {
        var q = self
        var r = 0
        var i = groups.count - 1
        while i >= 0 {
            let v: Int = r * BigWhole.BASE + groups[i]
            q.groups[i] = v / b
            r = v % b
            i -= 1
        }
        q.tidy()
        if negative && r != 0 {
            q = q.add(BigWhole(-1))
            r = b - r
        }
        return (quotient: q, remainder: r)
    }

    /** Java's `testBit(0)`. */
    func isOdd() -> Bool {
        return group(0) % 2 == 1
    }

    /** The value of a number that is known to be small (`isBeyond` was asked). */
    func intValue() -> Int {
        var v = 0
        for g in groups.reversed() {
            v = v &* BigWhole.BASE &+ g
        }
        return negative ? 0 &- v : v
    }

    /** Java's `new BigDecimal(this).movePointLeft(places).doubleValue()`. */
    func doubleValue(_ places: Int) -> Double {
        var digits: [UInt8] = []
        for c in toString().utf8 where c != 45 {
            digits.append(c - 48)
        }
        let d: Double = JDecimal(digits: digits, scale: places).doubleValue()
        return negative ? -d : d
    }

    func toString() -> String {
        guard let top = groups.last else {
            return "0"
        }
        var s: String = (negative ? "-" : "") + String(top)
        for g in groups.dropLast().reversed() {
            s += jPad(g, 6)
        }
        return s
    }
}

/**
 * Dates, times of day and durations as workbooks store them (a serial number of days, or ISO 8601
 * text), and the text each is shown as: `2024-01-15 00:00:00`, `13:30:00`,
 * `2024-01-15`, `1 day, 2:00:00`.
 */
enum ImporterDates {

    /** The value is outside what a date or a duration can hold. */
    final class OutOfRange: JException {
    }

    private static let SECS_PER_DAY = 86400
    private static let US_PER_SECOND = 1_000_000
    private static let US_PER_DAY = 86_400_000_000
    private static let MAX_DELTA_DAYS = 999_999_999

    /** A duration: whole days, seconds within the day and microseconds within the second (both never negative). */
    final class Span {
        let days: Int
        let seconds: Int
        let micros: Int

        init(_ days: Int, _ seconds: Int, _ micros: Int) {
            self.days = days
            self.seconds = seconds
            self.micros = micros
        }

        /** `1 day, 2:03:04.500000`; the days are left out when there are none. */
        func text() -> String {
            var mm = seconds / 60
            let ss = seconds % 60
            let hh = mm / 60
            mm = mm % 60
            var s: String = String(hh) + ":" + jPad(mm, 2) + ":" + jPad(ss, 2)
            if days != 0 {
                let unit: String = abs(days) != 1 ? " days, " : " day, "
                s = String(days) + unit + s
            }
            if micros != 0 {
                s += "." + jPad(micros, 6)
            }
            return s
        }

        fileprivate func totalMicros() -> BigWhole {
            let whole = BigWhole(days).multiply(ImporterDates.US_PER_DAY)
            return whole.add(BigWhole(seconds * 1_000_000 + micros))
        }
    }

    private static func span(_ micros: BigWhole) throws -> Span {
        let sm = micros.floorDivMod(US_PER_SECOND)
        let ds = sm.quotient.floorDivMod(SECS_PER_DAY)
        if ds.quotient.isBeyond(MAX_DELTA_DAYS) {
            throw OutOfRange("days=" + ds.quotient.toString() + "; must have magnitude <= 999999999")
        }
        return Span(ds.quotient.intValue(), ds.remainder, sm.remainder)
    }

    /** Sums parts given as numbers of some unit into whole microseconds, rounding half to even once at the end. */
    private final class Accumulator {
        private var micros = BigWhole(0)
        private var leftover: Double = 0.0

        func add(_ value: Double, _ microsPerUnit: Int) throws {
            if value.isNaN {
                throw IllegalArgumentException("cannot convert float NaN to integer")
            }
            if value.isInfinite {
                throw OutOfRange("cannot convert float infinity to integer")
            }
            let whole: Double = value < 0 ? value.rounded(.up) : value.rounded(.down)
            let fraction: Double = value - whole
            micros = micros.add(BigWhole(whole: whole).multiply(microsPerUnit))
            if fraction == 0.0 {
                return
            }
            let part: Double = fraction * Double(microsPerUnit)
            let partWhole: Double = part < 0 ? part.rounded(.up) : part.rounded(.down)
            micros = micros.add(BigWhole(whole: partWhole))
            leftover += part - partWhole
        }

        func add(_ value: BigWhole, _ microsPerUnit: Int) {
            micros = micros.add(value.multiply(microsPerUnit))
        }

        func finish() throws -> Span {
            if leftover != 0.0 {
                var whole: Double = Accumulator.awayFromZero(leftover)
                if abs(whole - leftover) == 0.5 {
                    // exactly half way: to the even microsecond
                    let odd: Double = micros.isOdd() ? 1.0 : 0.0
                    whole = 2.0 * Accumulator.awayFromZero((leftover + odd) * 0.5) - odd
                }
                micros = micros.add(BigWhole(whole: whole))
            }
            return try ImporterDates.span(micros)
        }

        private static func awayFromZero(_ x: Double) -> Double {
            return x < 0 ? -((-x + 0.5).rounded(.down)) : (x + 0.5).rounded(.down)
        }
    }

    // ------------------------------------------------------------------ serial numbers

    // PORT: Java's parameter is a `Number`, which is a `BigInteger` for a whole number and a `Double`
    // for any other. Here a whole number is an `Int` or, beyond 64 bits, a `JBigInt`.
    /** The value when it is a whole number; nil when it is a float. */
    private static func bigInteger(_ value: Any?) -> BigWhole? {
        let v: Any? = jValue(value)
        if let n = v as? Int {
            return BigWhole(n)
        }
        if let n = v as? JBigInt {
            return BigWhole(text: n.text)
        }
        return nil
    }

    /**
     * The text of a cell that holds a serial number and is formatted as a duration. Durations
     * are rounded to the millisecond.
     */
    static func duration(_ value: Any?) throws -> String {
        let a = Accumulator()
        if let whole = bigInteger(value) {
            a.add(whole, 86_400_000_000)
        } else {
            try a.add(try Py.f(value), 86_400_000_000)
        }
        var td: Span = try a.finish()
        if td.micros != 0 {
            // round to millisecond precision
            let totalSeconds: Double = td.totalMicros().doubleValue(6)
            let b = Accumulator()
            try b.add(totalSeconds.rounded(.down), 1_000_000)
            b.add(BigWhole(roundToThousands(td.micros)), 1)
            td = try b.finish()
        }
        return td.text()
    }

    /** A whole number rounded to the nearest thousand, half way to the even thousand. */
    private static func roundToThousands(_ n: Int) -> Int {
        var q: Int = jFloorDiv(n, 1000)
        let r: Int = jFloorMod(n, 1000)
        if r > 500 || (r == 500 && (q & 1) == 1) {
            q += 1
        }
        return q * 1000
    }

    /**
     * The text of a cell that holds a serial number and is formatted as a date or time: a time of
     * day for values from 0 up to 1, else a date with its time. Times are rounded to the
     * millisecond. In the 1900 system the serial numbers below 60 are one day off (the year 1900
     * is counted as a leap year there).
     */
    static func dateTime(_ value: Any?, _ epoch1904: Bool) throws -> String {
        var day: Double
        let fraction: Double
        let v: Double
        if let whole = bigInteger(value) {
            if whole.isBeyond(MAX_DELTA_DAYS) {
                throw OutOfRange("days=" + whole.toString() + "; must have magnitude <= 999999999")
            }
            v = Double(whole.intValue())
            day = v
            fraction = 0.0
        } else {
            v = try Py.f(value)
            if v.isNaN || v.isInfinite {
                throw IllegalArgumentException("cannot convert float NaN to integer")
            }
            // floor division by 1 and its remainder
            var mod: Double = v.truncatingRemainder(dividingBy: 1.0)
            var div: Double = v - mod
            if mod != 0.0 {
                if mod < 0 {
                    mod += 1.0
                    div -= 1.0
                }
            } else {
                mod = 0.0
            }
            var floordiv: Double
            if div != 0.0 {
                floordiv = div.rounded(.down)
                if div - floordiv > 0.5 {
                    floordiv += 1.0
                }
            } else {
                floordiv = v.sign == .minus ? -0.0 : 0.0
            }
            day = floordiv
            fraction = mod
        }
        let ms: Int = jLong(jRint(fraction * Double(SECS_PER_DAY) * 1000.0))
        let diffDays: Int = jFloorDiv(ms, 86_400_000)
        let restMs: Int = jFloorMod(ms, 86_400_000)
        let seconds: Int = restMs / 1000
        let micros: Int = (restMs % 1000) * 1000
        if 0 <= v && v < 1 && diffDays == 0 {
            return timeText(seconds / 3600, (seconds / 60) % 60, seconds % 60, micros)
        }
        if 0 < v && v < 60 && !epoch1904 {
            day += 1
        }
        if abs(day) > Double(MAX_DELTA_DAYS) {
            throw OutOfRange("days=" + jStr(day) + "; must have magnitude <= 999999999")
        }
        let epoch: JLocalDateTime
        if epoch1904 {
            epoch = try JLocalDateTime.of(1904, 1, 1, 0, 0)
        } else {
            epoch = try JLocalDateTime.of(1899, 12, 30, 0, 0)
        }
        let at: JLocalDateTime
        do {
            let date: JLocalDateTime = try epoch.plusDays(jLong(day)).plusDays(diffDays)
            at = try date.plusSeconds(seconds).plusNanos(micros * 1000)
        } catch let e as JException where e is DateTimeException || e is ArithmeticException {
            throw OutOfRange("date value out of range")
        }
        if at.year < 1 || at.year > 9999 {
            throw OutOfRange("date value out of range")
        }
        return dateTimeText(at.year, at.month, at.day, at.hour, at.minute, at.second, at.nano / 1000)
    }

    private static func timeText(_ hour: Int, _ minute: Int, _ second: Int, _ micros: Int) -> String {
        let s: String = jPad(hour, 2) + ":" + jPad(minute, 2) + ":" + jPad(second, 2)
        return micros != 0 ? s + "." + jPad(micros, 6) : s
    }

    private static func dateText(_ year: Int, _ month: Int, _ day: Int) -> String {
        return jPad(year, 4) + "-" + jPad(month, 2) + "-" + jPad(day, 2)
    }

    private static func dateTimeText(_ year: Int, _ month: Int, _ day: Int, _ hour: Int, _ minute: Int, _ second: Int,
            _ micros: Int) -> String {
        return dateText(year, month, day) + " " + timeText(hour, minute, second, micros)
    }

    // ------------------------------------------------------------------ ISO 8601 text

    // PORT: Java's `\d` is 0 to 9 only, Foundation's is a digit of any script: `[0-9]` here. The
    // groups have names in Java; here they are taken by their numbers, listed below.
    private static let ISO: JPattern = JPattern.compile(
            "(([0-9]{4})-([0-9]{2})-([0-9]{2}))?T?"
            + "(([0-9]{2}):([0-9]{2})(:([0-9]{2})(\\.[0-9]{1,3})?)?)?Z?")
    private static let DATE = 1
    private static let YEAR = 2
    private static let MONTH = 3
    private static let DAY = 4
    private static let TIME = 5
    private static let HOUR = 6
    private static let MINUTE = 7
    private static let SECOND = 9
    private static let MICROSECOND = 10
    private static let ISO_DURATION: JPattern = JPattern.compile(
            "PT(([0-9]+)H)?(([0-9]+)M)?(([0-9]+(\\.[0-9]{1,3})?)S)?")
    private static let HOURS = 2
    private static let MINUTES = 4
    private static let SECONDS = 6

    private static func part(_ m: JMatcher, _ group: Int) throws -> Int {
        guard let g = m.group(group), !g.isEmpty else {
            return 0
        }
        return try jParseLong(g)
    }

    // PORT: called `any` in Java, which is a word of the language in Swift.
    private static func anyGroup(_ m: JMatcher) -> Bool {
        for i in 1...m.groupCount() {
            if let g = m.group(i), !g.isEmpty {
                return true
            }
        }
        return false
    }

    /**
     * The text of a cell that holds a date, a time, both, or a duration (`PT1H30M`) in
     * ISO 8601 form. Throws `IllegalArgumentException` for anything else.
     */
    static func iso(_ text: String) throws -> String {
        var m: JMatcher = ISO.matcher(text)
        if m.lookingAt() && anyGroup(m) {
            var micros = 0
            if let fractionText = m.group(MICROSECOND), !fractionText.isEmpty {
                micros = jLong(try jParseDouble(fractionText) * 1_000_000.0)
            }
            let date: String = m.group(DATE) ?? ""
            let time: String = m.group(TIME) ?? ""
            let hour: Int = try part(m, HOUR)
            let minute: Int = try part(m, MINUTE)
            let second: Int = try part(m, SECOND)
            if date.isEmpty {
                if hour > 23 {
                    throw IllegalArgumentException("hour must be in 0..23")
                }
                if minute > 59 {
                    throw IllegalArgumentException("minute must be in 0..59")
                }
                if second > 59 {
                    throw IllegalArgumentException("second must be in 0..59")
                }
                return timeText(hour, minute, second, micros)
            }
            let year: Int = try part(m, YEAR)
            let month: Int = try part(m, MONTH)
            let day: Int = try part(m, DAY)
            if year < 1 {
                throw IllegalArgumentException("year " + String(year) + " is out of range")
            }
            if month < 1 || month > 12 {
                throw IllegalArgumentException("month must be in 1..12")
            }
            if day < 1 || day > JLocalDateTime.lengthOfMonth(year, month) {
                throw IllegalArgumentException("day is out of range for month")
            }
            if time.isEmpty {
                return dateText(year, month, day)
            }
            if hour > 23 {
                throw IllegalArgumentException("hour must be in 0..23")
            }
            if minute > 59 {
                throw IllegalArgumentException("minute must be in 0..59")
            }
            if second > 59 {
                throw IllegalArgumentException("second must be in 0..59")
            }
            return dateTimeText(year, month, day, hour, minute, second, micros)
        }
        m = ISO_DURATION.matcher(text)
        if m.lookingAt() && anyGroup(m) {
            let a = Accumulator()
            let hours: String = m.group(HOURS) ?? ""
            let minutes: String = m.group(MINUTES) ?? ""
            let seconds: String = m.group(SECONDS) ?? ""
            // seconds first, then minutes, then hours: the order in which the parts are summed
            if !seconds.isEmpty {
                try a.add(try jParseDouble(seconds), 1_000_000)
            }
            if !minutes.isEmpty {
                try a.add(try jParseDouble(minutes), 60_000_000)
            }
            if !hours.isEmpty {
                try a.add(try jParseDouble(hours), 3_600_000_000)
            }
            return try a.finish().text()
        }
        throw IllegalArgumentException("Invalid datetime value " + text)
    }
}
