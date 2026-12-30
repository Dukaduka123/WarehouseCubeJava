import Foundation

/** Java's `MessageDigest.getInstance("SHA-1").digest(bytes)`: the 20 bytes of the SHA-1 digest. */
public func jSha1(_ bytes: [UInt8]) -> [UInt8] {
    var h0: UInt32 = 0x67452301
    var h1: UInt32 = 0xEFCDAB89
    var h2: UInt32 = 0x98BADCFE
    var h3: UInt32 = 0x10325476
    var h4: UInt32 = 0xC3D2E1F0

    var message = bytes
    let bitLength = UInt64(bytes.count) * 8
    message.append(0x80)
    while message.count % 64 != 56 {
        message.append(0)
    }
    for shift in stride(from: 56, through: 0, by: -8) {
        message.append(UInt8(truncatingIfNeeded: bitLength >> UInt64(shift)))
    }

    var w = [UInt32](repeating: 0, count: 80)
    var block = 0
    while block < message.count {
        for i in 0..<16 {
            let at = block + i * 4
            w[i] = UInt32(message[at]) << 24 | UInt32(message[at + 1]) << 16 | UInt32(message[at + 2]) << 8 | UInt32(message[at + 3])
        }
        for i in 16..<80 {
            let x = w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16]
            w[i] = (x << 1) | (x >> 31)
        }
        var a = h0
        var b = h1
        var c = h2
        var d = h3
        var e = h4
        for i in 0..<80 {
            var f: UInt32
            var k: UInt32
            if i < 20 {
                f = (b & c) | (~b & d)
                k = 0x5A827999
            } else if i < 40 {
                f = b ^ c ^ d
                k = 0x6ED9EBA1
            } else if i < 60 {
                f = (b & c) | (b & d) | (c & d)
                k = 0x8F1BBCDC
            } else {
                f = b ^ c ^ d
                k = 0xCA62C1D6
            }
            let t = ((a << 5) | (a >> 27)) &+ f &+ e &+ k &+ w[i]
            e = d
            d = c
            c = (b << 30) | (b >> 2)
            b = a
            a = t
        }
        h0 = h0 &+ a
        h1 = h1 &+ b
        h2 = h2 &+ c
        h3 = h3 &+ d
        h4 = h4 &+ e
        block += 64
    }

    var out: [UInt8] = []
    for h in [h0, h1, h2, h3, h4] {
        out.append(UInt8(truncatingIfNeeded: h >> 24))
        out.append(UInt8(truncatingIfNeeded: h >> 16))
        out.append(UInt8(truncatingIfNeeded: h >> 8))
        out.append(UInt8(truncatingIfNeeded: h))
    }
    return out
}

/** The bytes of a text in UTF-8: Java's `text.getBytes(StandardCharsets.UTF_8)`. */
public func jUtf8(_ text: String) -> [UInt8] {
    return Array(text.utf8)
}

/** Bytes as lower-case hexadecimal, two digits each. */
public func jHexText(_ bytes: [UInt8]) -> String {
    let digits: [UInt8] = Array("0123456789abcdef".utf8)
    var out: [UInt8] = []
    out.reserveCapacity(bytes.count * 2)
    for b in bytes {
        out.append(digits[Int(b >> 4)])
        out.append(digits[Int(b & 15)])
    }
    return String(decoding: out, as: UTF8.self)
}

/** Java's `UUID.randomUUID().toString().replace("-", "")`: 32 random hexadecimal digits. */
public func jRandomHex() -> String {
    return UUID().uuidString.lowercased().jReplace("-", "")
}
