import Foundation

/** How a decimal is rounded: Java's `RoundingMode.HALF_EVEN` and `HALF_UP`. */
public enum JRounding {
    case halfEven
    case halfUp
}

/**
 * Java's `BigDecimal`, as far as the program uses it: the exact decimal value of a double
 * (`new BigDecimal(x)`), rounded to a number of decimals or of significant digits and written out.
 * The sign is kept apart: the value here is never negative.
 */
public struct JDecimal {
    /** The digits of the unscaled value, the first not zero (one zero for 0). */
    public var digits: [UInt8]
    /** How many of the digits stand after the point; below zero, zeros are to be added. */
    public var scale: Int

    public init(digits: [UInt8], scale: Int) {
        self.digits = digits
        self.scale = scale
        normalize()
    }

    /** The shortest digits of a double: `new BigDecimal(Double.toString(x))`. */
    public init(_ shortest: JDigits) {
        self.init(digits: shortest.digits, scale: shortest.digits.count - 1 - shortest.exp10)
    }

    /** The exact value of the magnitude of a finite double: `new BigDecimal(x)`. */
    public init(_ x: Double) {
        let bits = abs(x).bitPattern
        let e = Int((bits >> 52) & 0x7ff)
        var m = bits & ((UInt64(1) << 52) - 1)
        var exp2 = -1074
        if e != 0 {
            m |= UInt64(1) << 52
            exp2 = e - 1075
        }
        if m == 0 {
            digits = [0]
            scale = 0
            return
        }
        // whole number: m * 2^exp2; fraction: m * 5^-exp2 with -exp2 decimals
        while exp2 < 0 && m & 1 == 0 {
            m >>= 1
            exp2 += 1
        }
        let base: UInt64 = 1_000_000_000
        var limbs: [UInt32] = []
        var rest = m
        while rest > 0 {
            limbs.append(UInt32(rest % base))
            rest /= base
        }
        func times(_ f: UInt64) {
            var carry: UInt64 = 0
            for i in 0..<limbs.count {
                let v = UInt64(limbs[i]) * f + carry
                limbs[i] = UInt32(v % base)
                carry = v / base
            }
            while carry > 0 {
                limbs.append(UInt32(carry % base))
                carry /= base
            }
        }
        if exp2 >= 0 {
            var left = exp2
            while left > 0 {
                let step = Swift.min(left, 29)
                times(UInt64(1) << UInt64(step))
                left -= step
            }
            scale = 0
        } else {
            var left = -exp2
            while left > 0 {
                let step = Swift.min(left, 13)
                var f: UInt64 = 1
                for _ in 0..<step {
                    f *= 5
                }
                times(f)
                left -= step
            }
            scale = -exp2
        }
        var out: [UInt8] = []
        out.reserveCapacity(limbs.count * 9)
        var i = limbs.count - 1
        while i >= 0 {
            var v = limbs[i]
            var nine = [UInt8](repeating: 0, count: 9)
            var k = 8
            while k >= 0 {
                nine[k] = UInt8(v % 10)
                v /= 10
                k -= 1
            }
            out.append(contentsOf: nine)
            i -= 1
        }
        digits = out
        normalize()
    }

    private mutating func normalize() {
        var lead = 0
        while lead < digits.count - 1 && digits[lead] == 0 {
            lead += 1
        }
        if lead > 0 {
            digits.removeFirst(lead)
        }
        if digits.isEmpty {
            digits = [0]
        }
    }

    public var isZero: Bool {
        return digits.count == 1 && digits[0] == 0
    }

    /** Java's `precision()`: the number of digits of the unscaled value. */
    public func precision() -> Int {
        return digits.count
    }

    /** Java's `setScale(places, mode)`. */
    public func setScale(_ places: Int, _ mode: JRounding) -> JDecimal {
        if places >= scale {
            if isZero {
                return JDecimal(digits: [0], scale: places)
            }
            return JDecimal(digits: digits + [UInt8](repeating: 0, count: places - scale), scale: places)
        }
        let drop = scale - places
        var d = digits
        if d.count < drop + 1 {
            d = [UInt8](repeating: 0, count: drop + 1 - d.count) + d
        }
        let keep = d.count - drop
        var kept = Array(d[0..<keep])
        let first = d[keep]
        var restNonZero = false
        var i = keep + 1
        while i < d.count {
            if d[i] != 0 {
                restNonZero = true
                break
            }
            i += 1
        }
        var up = false
        switch mode {
        case .halfUp:
            up = first >= 5
        case .halfEven:
            up = first > 5 || (first == 5 && (restNonZero || kept[keep - 1] % 2 == 1))
        }
        if up {
            var k = keep - 1
            while k >= 0 {
                if kept[k] == 9 {
                    kept[k] = 0
                    k -= 1
                } else {
                    kept[k] += 1
                    break
                }
            }
            if k < 0 {
                kept.insert(1, at: 0)
            }
        }
        return JDecimal(digits: kept, scale: places)
    }

    /** Java's `round(new MathContext(n, mode))`: to `n` significant digits. */
    public func roundSignificant(_ n: Int, _ mode: JRounding) -> JDecimal {
        if digits.count <= n {
            return self
        }
        var r = setScale(scale - (digits.count - n), mode)
        if r.digits.count > n {
            // 999999.5 became 1000000: one digit more, the last a zero
            r.digits.removeLast()
            r.scale -= 1
        }
        return r
    }

    /** Java's `stripTrailingZeros()`. */
    public func stripTrailingZeros() -> JDecimal {
        if isZero {
            return JDecimal(digits: [0], scale: 0)
        }
        var d = digits
        var s = scale
        while d.count > 1 && d[d.count - 1] == 0 {
            d.removeLast()
            s -= 1
        }
        return JDecimal(digits: d, scale: s)
    }

    /** Java's `movePointLeft(n)` (to the right for a negative `n`). */
    public func movePointLeft(_ n: Int) -> JDecimal {
        return JDecimal(digits: digits, scale: scale + n)
    }

    /** Java's `toPlainString()`, without a sign. */
    public func plain() -> String {
        var out: [UInt8] = []
        if scale <= 0 {
            if isZero {
                return "0"
            }
            for d in digits {
                out.append(48 + d)
            }
            out.append(contentsOf: [UInt8](repeating: 48, count: -scale))
            return String(decoding: out, as: UTF8.self)
        }
        var d = digits
        if d.count < scale + 1 {
            d = [UInt8](repeating: 0, count: scale + 1 - d.count) + d
        }
        let whole = d.count - scale
        for i in 0..<d.count {
            if i == whole {
                out.append(46)
            }
            out.append(48 + d[i])
        }
        return String(decoding: out, as: UTF8.self)
    }

    /** Java's `doubleValue()`: the double nearest to it. */
    public func doubleValue() -> Double {
        if isZero {
            return 0.0
        }
        var out: [UInt8] = []
        for d in digits {
            out.append(48 + d)
        }
        return Double(String(decoding: out, as: UTF8.self) + "e" + String(-scale)) ?? 0.0
    }
}
