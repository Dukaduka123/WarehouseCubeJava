import Foundation

/**
 * The Mersenne Twister (MT19937) with the seeding and the derived methods of the reference
 * implementation the original application relied on, so that a given seed produces the same
 * shuffles here as it did there. Only what the application uses is provided.
 */
public final class PyRandom {
    private static let N = 624
    private static let M = 397
    private var mt = [UInt32](repeating: 0, count: 624)
    private var index = 625

    public init(_ seed: Int) {
        self.seed(seed)
    }

    /** Seeds from an integer the way the reference does: by the 32-bit words of its absolute value. */
    public func seed(_ seed: Int) {
        let a = seed.magnitude
        var key: [UInt32] = [UInt32(truncatingIfNeeded: a)]
        if a >> 32 != 0 {
            key.append(UInt32(truncatingIfNeeded: a >> 32))
        }
        initByArray(key)
    }

    private func initGenrand(_ s: UInt32) {
        mt[0] = s
        for i in 1..<PyRandom.N {
            mt[i] = 1812433253 &* (mt[i - 1] ^ (mt[i - 1] >> 30)) &+ UInt32(i)
        }
        index = PyRandom.N
    }

    private func initByArray(_ key: [UInt32]) {
        let N = PyRandom.N
        initGenrand(19650218)
        var i = 1
        var j = 0
        var k = Swift.max(N, key.count)
        while k > 0 {
            mt[i] = (mt[i] ^ ((mt[i - 1] ^ (mt[i - 1] >> 30)) &* 1664525)) &+ key[j] &+ UInt32(j)
            i += 1
            j += 1
            if i >= N {
                mt[0] = mt[N - 1]
                i = 1
            }
            if j >= key.count {
                j = 0
            }
            k -= 1
        }
        k = N - 1
        while k > 0 {
            mt[i] = (mt[i] ^ ((mt[i - 1] ^ (mt[i - 1] >> 30)) &* 1566083941)) &- UInt32(i)
            i += 1
            if i >= N {
                mt[0] = mt[N - 1]
                i = 1
            }
            k -= 1
        }
        mt[0] = 0x80000000
    }

    private func nextInt32() -> UInt32 {
        let N = PyRandom.N
        let M = PyRandom.M
        if index >= N {
            var kk = 0
            while kk < N - M {
                let y = (mt[kk] & 0x80000000) | (mt[kk + 1] & 0x7fffffff)
                mt[kk] = mt[kk + M] ^ (y >> 1) ^ ((y & 1) != 0 ? 0x9908b0df : 0)
                kk += 1
            }
            while kk < N - 1 {
                let y = (mt[kk] & 0x80000000) | (mt[kk + 1] & 0x7fffffff)
                mt[kk] = mt[kk + (M - N)] ^ (y >> 1) ^ ((y & 1) != 0 ? 0x9908b0df : 0)
                kk += 1
            }
            let y = (mt[N - 1] & 0x80000000) | (mt[0] & 0x7fffffff)
            mt[N - 1] = mt[M - 1] ^ (y >> 1) ^ ((y & 1) != 0 ? 0x9908b0df : 0)
            index = 0
        }
        var y = mt[index]
        index += 1
        y ^= y >> 11
        y ^= (y << 7) & 0x9d2c5680
        y ^= (y << 15) & 0xefc60000
        y ^= y >> 18
        return y
    }

    /** A float in [0, 1) with 53 random bits. */
    public func random() -> Double {
        let a = nextInt32() >> 5
        let b = nextInt32() >> 6
        return (Double(a) * 67108864.0 + Double(b)) * (1.0 / 9007199254740992.0)
    }

    /** `k` random bits, 0 < k <= 32. */
    public func getRandBits(_ k: Int) throws -> Int {
        if k <= 0 || k > 32 {
            throw IllegalArgumentException("k must be between 1 and 32")
        }
        return Int(nextInt32() >> UInt32(32 - k))
    }

    /** A whole number in [0, n), n >= 1 and below 2^32, without modulo bias. */
    public func randBelow(_ n: Int) throws -> Int {
        if n <= 0 {
            throw IllegalArgumentException("n must be positive")
        }
        let k = 32 - UInt32(truncatingIfNeeded: n).leadingZeroBitCount
        var r = try getRandBits(k)
        while r >= n {
            r = try getRandBits(k)
        }
        return r
    }

    /** A whole number in [a, b], both included. */
    public func randInt(_ a: Int, _ b: Int) throws -> Int {
        return a + (try randBelow(b - a + 1))
    }

    /** Shuffles the list in place (Fisher-Yates from the end, as the reference does). */
    public func shuffle<T>(_ x: JList<T>) throws {
        var i = x.size() - 1
        while i > 0 {
            let j = try randBelow(i + 1)
            x.swap(i, j)
            i -= 1
        }
    }

    public func choice<T>(_ x: JList<T>) throws -> T {
        return x.get(try randBelow(x.size()))
    }
}
