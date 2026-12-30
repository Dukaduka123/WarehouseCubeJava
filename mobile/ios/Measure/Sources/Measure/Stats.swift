import Foundation

/** Robust statistics on small arrays. */
public final class Stats {
    private init() {
    }

    /** MAD of a normal distribution times this is its standard deviation. */
    public static let MAD_TO_SIGMA: Double = 1.4826

    /** The value at fraction `p` (0..1) of the first `n` values, linearly interpolated; the array is not changed. */
    public static func percentile(_ values: [Double], _ n: Int, _ p: Double) -> Double {
        if n <= 0 {
            return Double.nan
        }
        var s = jCopyOf(values, n)
        jSortPrefix(&s, n)
        return sortedPercentile(s, n, p)
    }

    public static func sortedPercentile(_ sorted: [Double], _ n: Int, _ p: Double) -> Double {
        if n <= 0 {
            return Double.nan
        }
        let at: Double = jMax(0, jMin(1, p)) * Double(n - 1)
        let lo: Int = jInt(at.rounded(.down))
        let hi: Int = min(n - 1, lo + 1)
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (at - Double(lo))
    }

    public static func median(_ values: [Double], _ n: Int) -> Double {
        return percentile(values, n, 0.5)
    }

    /** The median absolute deviation from `center`. */
    public static func mad(_ values: [Double], _ n: Int, _ center: Double) -> Double {
        if n <= 0 {
            return Double.nan
        }
        var d = [Double](repeating: 0, count: n)
        for i in 0..<n {
            d[i] = abs(values[i] - center)
        }
        return median(d, n)
    }

    /** A robust standard deviation: 1.4826 times the MAD around the median. */
    public static func robustSigma(_ values: [Double], _ n: Int) -> Double {
        return n == 0 ? Double.nan : MAD_TO_SIGMA * mad(values, n, median(values, n))
    }

    /**
     * The angle the given angles (radians) span on the circle: 2π minus their largest gap.
     * Zero for fewer than two angles.
     */
    public static func angularSpan(_ angles: [Double], _ n: Int) -> Double {
        if n < 2 {
            return 0
        }
        let twoPi: Double = 2 * Double.pi
        var s = [Double](repeating: 0, count: n)
        for i in 0..<n {
            let a: Double = angles[i].truncatingRemainder(dividingBy: twoPi)
            s[i] = a < 0 ? a + twoPi : a
        }
        jSortPrefix(&s, n)
        var gap: Double = s[0] + twoPi - s[n - 1]
        for i in 1..<n {
            gap = jMax(gap, s[i] - s[i - 1])
        }
        return twoPi - gap
    }
}

// ---------------------------------------------------------------------- what Java does by itself
//
// Small helpers, used by the whole module, that behave as the Java they stand for: a cast to int
// that cuts towards zero, turns NaN into 0 and stops at the ends of the 32-bit range; Math.min and
// Math.max, which give NaN when either number is NaN; Arrays.sort, which puts NaN last; and
// Arrays.copyOf, which cuts an array or fills it up with zeros.

/** Java's `(int) v`. */
@inline(__always)
func jInt(_ v: Double) -> Int {
    if v != v {
        return 0
    }
    if v >= 2147483647.0 {
        return 2147483647
    }
    if v <= -2147483648.0 {
        return -2147483648
    }
    return Int(v)
}

/** Java's `Math.round(v)`: the nearest whole number, a half going up. */
func jRound(_ v: Double) -> Int {
    if v != v {
        return 0
    }
    let f: Double = v.rounded(.down)
    let r: Double = (v - f) >= 0.5 ? f + 1 : f
    if r >= 9223372036854775807.0 {
        return Int.max
    }
    if r <= -9223372036854775808.0 {
        return Int.min
    }
    return Int(r)
}

/** Java's `(int) Math.round(v)`, kept inside the 32-bit range. */
func jRoundInt(_ v: Double) -> Int {
    let r: Int = jRound(v)
    if r > 2147483647 {
        return 2147483647
    }
    if r < -2147483648 {
        return -2147483648
    }
    return r
}

/** Java's `Math.min` for doubles. */
@inline(__always)
func jMin(_ a: Double, _ b: Double) -> Double {
    if a != a {
        return a
    }
    if b != b {
        return b
    }
    if a == b {
        return a.sign == .minus ? a : b
    }
    return a < b ? a : b
}

/** Java's `Math.max` for doubles. */
@inline(__always)
func jMax(_ a: Double, _ b: Double) -> Double {
    if a != a {
        return a
    }
    if b != b {
        return b
    }
    if a == b {
        return a.sign == .minus ? b : a
    }
    return a > b ? a : b
}

/** Java's `Double.compare(a, b) < 0`: −0 before +0, NaN after everything. */
@inline(__always)
func jLess(_ a: Double, _ b: Double) -> Bool {
    if a < b {
        return true
    }
    if a > b {
        return false
    }
    if a == b {
        if a == 0 {
            return a.sign == .minus && b.sign == .plus
        }
        return false
    }
    // at least one of them is NaN
    let aNaN: Bool = a != a
    let bNaN: Bool = b != b
    return !aNaN && bNaN
}

/** Java's `Arrays.sort(a, 0, n)`: only the first `n` elements are sorted. */
func jSortPrefix(_ a: inout [Double], _ n: Int) {
    if n <= 1 {
        return
    }
    if n >= a.count {
        a.sort(by: jLess)
        return
    }
    a[0..<n].sort(by: jLess)
}

/** Java's `Arrays.copyOf(a, n)`. */
func jCopyOf(_ a: [Double], _ n: Int) -> [Double] {
    if n <= a.count {
        return Array(a[0..<n])
    }
    var out = a
    out.append(contentsOf: [Double](repeating: 0, count: n - a.count))
    return out
}

func jCopyOf(_ a: [Float], _ n: Int) -> [Float] {
    if n <= a.count {
        return Array(a[0..<n])
    }
    var out = a
    out.append(contentsOf: [Float](repeating: 0, count: n - a.count))
    return out
}

func jCopyOf(_ a: [Int], _ n: Int) -> [Int] {
    if n <= a.count {
        return Array(a[0..<n])
    }
    var out = a
    out.append(contentsOf: [Int](repeating: 0, count: n - a.count))
    return out
}

func jCopyOf(_ a: [Bool], _ n: Int) -> [Bool] {
    if n <= a.count {
        return Array(a[0..<n])
    }
    var out = a
    out.append(contentsOf: [Bool](repeating: false, count: n - a.count))
    return out
}

/** Java's `Math.toRadians`. */
@inline(__always)
func jToRadians(_ degrees: Double) -> Double {
    return degrees * 0.017453292519943295
}

/** Java's `Math.toDegrees`. */
@inline(__always)
func jToDegrees(_ radians: Double) -> Double {
    return radians * 57.29577951308232
}

/** Java's `Math.signum`. */
@inline(__always)
func jSignum(_ v: Double) -> Double {
    if v > 0 {
        return 1
    }
    if v < 0 {
        return -1
    }
    return v
}

/**
 * The shortest decimal digits that name a number, as Java's `Double.toString` and its
 * `String.format` start from: the value is 0.d₁d₂d₃… × 10^pointPos. No digits for zero.
 */
struct JDigits {
    var digits: [Int]
    var pointPos: Int
}

/** The digits of a finite number that is not negative. */
func jDigits(_ magnitude: Double) -> JDigits {
    let text: String = "\(magnitude)"
    var digits: [Int] = []
    var intCount = 0
    var exp = 0
    var expNegative = false
    var part = 0                                       // 0 before the point, 1 after it, 2 the exponent
    for u in text.utf8 {
        if u >= 48 && u <= 57 {
            let digit = Int(u) - 48
            if part == 0 {
                digits.append(digit)
                intCount += 1
            } else if part == 1 {
                digits.append(digit)
            } else {
                exp = exp * 10 + digit
            }
        } else if u == 46 {
            part = 1
        } else if u == 101 || u == 69 {
            part = 2
        } else if u == 45 {
            if part == 2 {
                expNegative = true
            }
        }
    }
    if expNegative {
        exp = -exp
    }
    var pointPos = intCount + exp
    var lead = 0
    while lead < digits.count && digits[lead] == 0 {
        lead += 1
    }
    if lead > 0 {
        digits.removeFirst(lead)
        pointPos -= lead
    }
    while digits.count > 0 && digits[digits.count - 1] == 0 {
        digits.removeLast()
    }
    if digits.isEmpty {
        pointPos = 0
    }
    return JDigits(digits: digits, pointPos: pointPos)
}

/**
 * Java's `String.format(Locale.US, "%.<places>f", value)`: the shortest digits of the number,
 * rounded half up at the last place that is written.
 */
func jFixed(_ value: Double, _ places: Int) -> String {
    if value != value {
        return "NaN"
    }
    if value.isInfinite {
        return value > 0 ? "Infinity" : "-Infinity"
    }
    let places = max(0, places)
    let negative: Bool = value.sign == .minus
    let parsed = jDigits(abs(value))
    var ds: [Int] = parsed.digits
    var pointPos: Int = parsed.pointPos
    let keep: Int = pointPos + places
    if keep < 0 {
        ds = []
        pointPos = 0
    } else if keep < ds.count {
        let up: Bool = ds[keep] >= 5
        ds = Array(ds[0..<keep])
        if up {
            var i = keep - 1
            var carry = true
            while i >= 0 && carry {
                if ds[i] == 9 {
                    ds[i] = 0
                } else {
                    ds[i] += 1
                    carry = false
                }
                i -= 1
            }
            if carry {
                ds.insert(1, at: 0)
                pointPos += 1
            }
        }
    }
    var out: String = negative ? "-" : ""
    if pointPos <= 0 {
        out += "0"
    } else {
        for i in 0..<pointPos {
            out += i < ds.count ? String(ds[i]) : "0"
        }
    }
    if places > 0 {
        out += "."
        for j in 0..<places {
            let i = pointPos + j
            out += (i >= 0 && i < ds.count) ? String(ds[i]) : "0"
        }
    }
    return out
}
