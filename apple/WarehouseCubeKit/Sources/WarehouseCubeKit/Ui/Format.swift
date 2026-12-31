import Foundation

/** Numbers, dates and durations for reading. */
public enum Format {

    private static func known(_ v: Double?) -> Double? {
        guard let d = v, !d.isNaN, !d.isInfinite else {
            return nil
        }
        return d
    }

    public static func percent(_ value: Double?) -> String {
        return percent(value, 0)
    }

    public static func percent(_ value: Double?, _ decimals: Int) -> String {
        guard let v = known(value) else {
            return "–"
        }
        return Js.toFixed(v * 100, decimals) + "%"
    }

    public static func count(_ value: Double?) -> String {
        guard let v = known(value) else {
            return "–"
        }
        return Js.grouped(v, 0)
    }

    // PORT: Java's one method takes a `Number` of any kind.
    public static func count(_ value: Int?) -> String {
        guard let v = value else {
            return "–"
        }
        return Js.grouped(Double(v), 0)
    }

    public static func plural(_ n: Double, _ one: String) -> String {
        return plural(n, one, one + "s")
    }

    public static func plural(_ n: Double, _ one: String, _ many: String) -> String {
        return count(n) + " " + (n == 1 ? one : many)
    }

    // PORT: in Java a whole number becomes a double by itself; here these two do it.
    public static func plural(_ n: Int, _ one: String) -> String {
        return plural(Double(n), one)
    }

    public static func plural(_ n: Int, _ one: String, _ many: String) -> String {
        return plural(Double(n), one, many)
    }

    private static let MONTHS: JList<String> = JList<String>.of("Jan", "Feb", "Mar", "Apr", "May", "Jun",
            "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** A moment as "Dec 25, 4:19 PM" in the local time zone; empty when there is none or it cannot be read. */
    public static func dateTime(_ iso: String?) -> String {
        guard let text = iso, !text.isEmpty, let at = read(text.jTrim()) else {
            return ""
        }
        let locale: Locale = Locale.current
        if locale.languageCode == "en" {
            let hour: Int = at.hour % 12 == 0 ? 12 : at.hour % 12
            let day: String = MONTHS.get(at.month - 1) + " " + String(at.day)
            return day + ", " + String(hour) + ":" + jPad(at.minute, 2) + (at.hour < 12 ? " AM" : " PM")
        }
        let names = DateFormatter()
        names.locale = locale
        let months: [String] = names.shortMonthSymbols ?? []
        let month: String = at.month <= months.count ? months[at.month - 1] : MONTHS.get(at.month - 1)
        return String(at.day) + " " + month + ", " + jPad(at.hour, 2) + ":" + jPad(at.minute, 2)
    }

    /** A moment, given in seconds of universal time, on the clock of the local time zone. */
    private static func local(_ epochSecond: Int) throws -> JLocalDateTime {
        let date = Date(timeIntervalSince1970: Double(epochSecond))
        return try JLocalDateTime.fromEpochSecond(epochSecond + TimeZone.current.secondsFromGMT(for: date))
    }

    /** `n` digits at a place, as a number. */
    private static func digits(_ u: [UInt8], _ at: Int, _ n: Int) -> Int? {
        if at + n > u.count {
            return nil
        }
        var v: Int = 0
        for i in at..<(at + n) {
            if u[i] < 48 || u[i] > 57 {
                return nil
            }
            v = v * 10 + Int(u[i]) - 48
        }
        return v
    }

    private static func isAt(_ u: [UInt8], _ at: Int, _ c: UInt8) -> Bool {
        return at < u.count && u[at] == c
    }

    // PORT: Java's parsers of `java.time` one after the other: a date and time with an offset or in
    // UTC, one without (the local time), a date alone (its start in UTC). Years have four digits
    // here. A local time that a change to summer time skips is shown as it is written.
    private static func read(_ iso: String) -> JLocalDateTime? {
        let u: [UInt8] = Array(iso.utf8)
        guard let year = digits(u, 0, 4), isAt(u, 4, 45), let month = digits(u, 5, 2), isAt(u, 7, 45),
              let day = digits(u, 8, 2) else {                           // '-'
            return nil
        }
        do {
            if u.count == 10 {
                return try local(JLocalDateTime.of(year, month, day, 0, 0).toEpochSecond())
            }
            guard isAt(u, 10, 84) || isAt(u, 10, 116), let hour = digits(u, 11, 2), isAt(u, 13, 58),
                  let minute = digits(u, 14, 2) else {                   // 'T', 't', ':'
                return nil
            }
            var i: Int = 16
            var second: Int = 0
            if isAt(u, i, 58) {
                guard let s = digits(u, i + 1, 2) else {
                    return nil
                }
                second = s
                i += 3
                if isAt(u, i, 46) {                                      // '.'
                    i += 1
                    let from: Int = i
                    while i < u.count && u[i] >= 48 && u[i] <= 57 {
                        i += 1
                    }
                    if i - from > 9 {
                        return nil
                    }
                }
            }
            let written: JLocalDateTime = try JLocalDateTime.of(year, month, day, hour, minute, second)
            if i == u.count {
                return written
            }
            guard let offset = offsetSeconds(u, i) else {
                return nil
            }
            return try local(written.toEpochSecond() - offset)
        } catch {
            return nil                                                   // a date or time that does not exist
        }
    }

    /** "Z", "+01", "+01:00", "+01:00:00" up to the end of the text, in seconds. */
    private static func offsetSeconds(_ u: [UInt8], _ from: Int) -> Int? {
        if from + 1 == u.count && (u[from] == 90 || u[from] == 122) {    // 'Z', 'z'
            return 0
        }
        guard isAt(u, from, 43) || isAt(u, from, 45), let hours = digits(u, from + 1, 2) else {      // '+', '-'
            return nil
        }
        var rest: [UInt8] = Array(u[(from + 3)...])
        if rest.count == 3 && rest[0] == 58 {
            rest.removeFirst()
        } else if rest.count == 6 && rest[0] == 58 && rest[3] == 58 {
            rest.remove(at: 3)
            rest.removeFirst()
        } else if !rest.isEmpty {
            return nil
        }
        guard let minutes = rest.count >= 2 ? digits(rest, 0, 2) : 0, let seconds = rest.count == 4 ? digits(rest, 2, 2) : 0 else {
            return nil
        }
        let total: Int = hours * 3600 + minutes * 60 + seconds
        if minutes > 59 || seconds > 59 || total > 18 * 3600 {
            return nil
        }
        return u[from] == 45 ? -total : total
    }

    /** "4.2 s", "1 min 12 s" */
    public static func seconds(_ value: Double?) -> String {
        guard let v = known(value) else {
            return "–"
        }
        if v < 60 {
            return (v < 10 ? Js.toFixed(v, 1) : Js.str(Js.round(v))) + " s"
        }
        let minutes: String = Js.str((v / 60).rounded(.down))
        return minutes + " min " + Js.str(Js.round(v.truncatingRemainder(dividingBy: 60))) + " s"
    }

    public static let TURN_LABEL: JMap<String, String> = ordered(
            "none", "As entered",
            "spun", "Quarter turn on the floor",
            "side", "Laid on its side",
            "end", "Stood on its end")

    public static let ROTATION_LABEL: JMap<String, String> = ordered(
            "any", "Any way",
            "upright", "This side up",
            "fixed", "Do not turn")

    private static func ordered(_ kv: String...) -> JMap<String, String> {
        let m = JMap<String, String>()
        var i: Int = 0
        while i + 1 < kv.count {
            m.put(kv[i], kv[i + 1])
            i += 2
        }
        return m
    }
}
