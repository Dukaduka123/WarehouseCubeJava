import Foundation

// Compressing and decompressing (deflate, zlib, gzip) and their check sums, which the Java program
// takes from its library. Compressed data comes from files of all kinds: whatever is wrong with it
// is an `IOException`, never the end of the app.

public enum JZip {
    // ------------------------------------------------------------------ the methods for the program

    /** Raw deflate data back to what it was; an `IOException` when it is damaged or gives more than `limit` bytes. */
    public static func inflate(_ data: [UInt8], _ limit: Int) throws -> [UInt8] {
        return try JZip.inflateFrom(data, 0, data.count, limit, 0).bytes
    }

    /** Raw deflate data. */
    public static func deflate(_ data: [UInt8]) -> [UInt8] {
        var worker = ZipDeflater(data)
        worker.run()
        return worker.out
    }

    /** zlib data (a header, deflate data, a check sum), as a PDF holds it. */
    public static func zlibDeflate(_ data: [UInt8]) -> [UInt8] {
        var out: [UInt8] = [0x78, 0x9C]
        out.append(contentsOf: JZip.deflate(data))
        let sum = Int(JZip.adler32(data))
        out.append(UInt8((sum >> 24) & 255))
        out.append(UInt8((sum >> 16) & 255))
        out.append(UInt8((sum >> 8) & 255))
        out.append(UInt8(sum & 255))
        return out
    }

    public static func zlibInflate(_ data: [UInt8], _ limit: Int) throws -> [UInt8] {
        if data.count < 2 {
            throw IOException(JZip.TRUNCATED)
        }
        let method = Int(data[0])
        let flags = Int(data[1])
        if (method * 256 + flags) % 31 != 0 {
            throw IOException("incorrect header check")
        }
        if (method & 15) != 8 {
            throw IOException("unknown compression method")
        }
        if (method >> 4) > 7 {
            throw IOException("invalid window size")
        }
        if (flags & 32) != 0 {
            throw IOException("a preset dictionary is needed")
        }
        let got = try JZip.inflateFrom(data, 2, data.count, limit, 0)
        let at = got.next
        if data.count - at < 4 {
            throw IOException(JZip.TRUNCATED)
        }
        let high = Int(data[at]) * 16777216 + Int(data[at + 1]) * 65536
        let sum = high + Int(data[at + 2]) * 256 + Int(data[at + 3])
        if sum != Int(JZip.adler32(got.bytes)) {
            throw IOException("incorrect data check")
        }
        return got.bytes
    }

    /** The content of a gzip file (of all its members, one after the other). */
    public static func gunzip(_ data: [UInt8]) throws -> [UInt8] {
        var out: [UInt8] = []
        var at = 0
        var members = 0
        while true {
            if data.count - at < 18 || data[at] != 0x1F || data[at + 1] != 0x8B {
                if members > 0 {
                    // what follows the last member is left alone, as Java does
                    return out
                }
                throw IOException("Not in GZIP format")
            }
            if data[at + 2] != 8 {
                throw IOException("Unsupported compression method")
            }
            let flags = Int(data[at + 3])
            at += 10
            if (flags & 4) != 0 {
                if data.count - at < 2 {
                    throw IOException(JZip.TRUNCATED)
                }
                at += 2 + Int(data[at]) + Int(data[at + 1]) * 256
            }
            if (flags & 8) != 0 {
                at = JZip.afterZero(data, at)
            }
            if (flags & 16) != 0 {
                at = JZip.afterZero(data, at)
            }
            if (flags & 2) != 0 {
                at += 2
            }
            if at >= data.count {
                throw IOException(JZip.TRUNCATED)
            }
            let got = try JZip.inflateFrom(data, at, data.count, Int.max, 0)
            at = got.next
            if data.count - at < 8 {
                throw IOException(JZip.TRUNCATED)
            }
            let low = Int(data[at]) + Int(data[at + 1]) * 256
            let sum = low + Int(data[at + 2]) * 65536 + Int(data[at + 3]) * 16777216
            if sum != Int(JZip.crc32(got.bytes)) {
                throw IOException("Corrupt GZIP trailer")
            }
            at += 8
            if members == 0 {
                out = got.bytes
            } else {
                out.append(contentsOf: got.bytes)
            }
            members += 1
        }
    }

    public static func crc32(_ data: [UInt8]) -> UInt32 {
        let table = JZip.CRC_TABLE
        var c: UInt32 = 0xFFFFFFFF
        for x in data {
            c = table[Int((c ^ UInt32(x)) & 255)] ^ (c >> 8)
        }
        return c ^ 0xFFFFFFFF
    }

    public static func adler32(_ data: [UInt8]) -> UInt32 {
        var a = 1
        var b = 0
        var i = 0
        while i < data.count {
            let stop = Swift.min(i + 5552, data.count)
            while i < stop {
                a += Int(data[i])
                b += a
                i += 1
            }
            a = a % 65521
            b = b % 65521
        }
        return UInt32(b * 65536 + a)
    }

    // ------------------------------------------------------------------ inside

    static let TRUNCATED: String = "Unexpected end of ZLIB input stream"

    static let CRC_TABLE: [UInt32] = JZip.makeCrcTable()

    private static func makeCrcTable() -> [UInt32] {
        var table = [UInt32](repeating: 0, count: 256)
        for n in 0..<256 {
            var c = UInt32(n)
            for _ in 0..<8 {
                c = (c & 1) != 0 ? 0xEDB88320 ^ (c >> 1) : c >> 1
            }
            table[n] = c
        }
        return table
    }

    /** The place after the next zero byte; the end of the data when there is none. */
    private static func afterZero(_ data: [UInt8], _ from: Int) -> Int {
        var i = from
        while i < data.count {
            i += 1
            if data[i - 1] == 0 {
                return i
            }
        }
        return data.count
    }

    /** What was decompressed, and the place in the data after it. */
    struct Inflated {
        let bytes: [UInt8]
        let next: Int

        init(_ bytes: [UInt8], _ next: Int) {
            self.bytes = bytes
            self.next = next
        }
    }

    /**
     * Decompresses the raw deflate data that starts at `from` and lies before `to`. After the data
     * `padding` zero bytes are taken as if they were there (Java's zip reader hands on one).
     */
    static func inflateFrom(_ data: [UInt8], _ from: Int, _ to: Int, _ limit: Int, _ padding: Int) throws -> Inflated {
        var worker = ZipInflater(data, from, to, limit, padding)
        try worker.run()
        return Inflated(worker.out, worker.next())
    }

    /** The first length of each length symbol 257..., and how many extra bits follow it; the same for distances. */
    static let LENGTH_BASE: [Int] = [3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258]
    static let LENGTH_EXTRA: [Int] = [0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0]
    static let DISTANCE_BASE: [Int] = [1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577]
    static let DISTANCE_EXTRA: [Int] = [0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13]
    /** The order in which the lengths of the code length codes are written. */
    static let CODE_ORDER: [Int] = [16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15]

    static let FIXED_LENGTHS: [Int] = JZip.makeFixedLengths()
    static let FIXED_DISTANCES: [Int] = [Int](repeating: 5, count: 30)

    private static func makeFixedLengths() -> [Int] {
        var lens = [Int](repeating: 8, count: 288)
        for i in 144..<256 {
            lens[i] = 9
        }
        for i in 256..<280 {
            lens[i] = 7
        }
        return lens
    }
}

/** A Huffman code to read with: a table for the codes of up to 10 bits, and the counts to work out the longer ones. */
private struct ZipCode {
    /** By the next 10 bits: 16 times the symbol plus the length of its code; 0 when the code is longer or there is none. */
    var fast: [Int]
    /** How many codes there are of each length. */
    var count: [Int]
    /** The symbols in the order of their codes. */
    var symbol: [Int]
    /** Codes are left over: some bits mean nothing. */
    var left: Int
    var longest: Int

    init(_ lens: [Int], _ from: Int, _ to: Int) {
        var count = [Int](repeating: 0, count: 16)
        for i in from..<to {
            count[lens[i]] += 1
        }
        count[0] = 0
        var left = 1
        var longest = 0
        for len in 1..<16 {
            left = left * 2 - count[len]
            if left < 0 {
                break
            }
            if count[len] > 0 {
                longest = len
            }
        }
        var fast = [Int](repeating: 0, count: 1024)
        var symbol = [Int](repeating: 0, count: to - from)
        if left >= 0 {
            var place = [Int](repeating: 0, count: 17)
            var code = [Int](repeating: 0, count: 17)
            for len in 1..<16 {
                place[len + 1] = place[len] + count[len]
                code[len + 1] = (code[len] + count[len]) * 2
            }
            for i in from..<to {
                let len = lens[i]
                if len == 0 {
                    continue
                }
                symbol[place[len]] = i - from
                place[len] += 1
                let c = code[len]
                code[len] += 1
                if len <= 10 {
                    var at = ZipCode.reversed(c, len)
                    while at < 1024 {
                        fast[at] = (i - from) * 16 + len
                        at += 1 << len
                    }
                }
            }
        }
        self.fast = fast
        self.count = count
        self.symbol = symbol
        self.left = left
        self.longest = longest
    }

    static func reversed(_ code: Int, _ len: Int) -> Int {
        var c = code
        var out = 0
        for _ in 0..<len {
            out = out * 2 + (c & 1)
            c = c >> 1
        }
        return out
    }

    /** As an entry of `fast`, bit by bit; -1 for bits that mean nothing, -2 when there are too few of them. */
    func slow(_ hold: Int, _ n: Int) -> Int {
        var code = 0
        var first = 0
        var index = 0
        for len in 1..<16 {
            if len > n {
                return -2
            }
            code += (hold >> (len - 1)) & 1
            let c = self.count[len]
            if code - c < first {
                return self.symbol[index + code - first] * 16 + len
            }
            index += c
            first = (first + c) * 2
            code = code * 2
        }
        return -1
    }
}

private struct ZipInflater {
    let data: [UInt8]
    let end: Int
    let limit: Int
    /** The end with the padding: from `end` up to it zero bytes are read. */
    let stop: Int
    var pos: Int
    /** Bits read from the data and not used yet, the next one lowest. */
    var hold: Int = 0
    var bits: Int = 0
    var out: [UInt8] = []
    var size: Int = 0

    static let FIXED_LITERALS: ZipCode = ZipCode(JZip.FIXED_LENGTHS, 0, 288)
    static let FIXED_DISTANCES: ZipCode = ZipCode(JZip.FIXED_DISTANCES, 0, 30)

    init(_ data: [UInt8], _ from: Int, _ to: Int, _ limit: Int, _ padding: Int) {
        self.data = data
        self.end = Swift.min(to, data.count)
        self.limit = limit
        self.pos = Swift.max(from, 0)
        self.stop = self.end + padding
    }

    /** The place in the data after the last byte that was used. */
    func next() -> Int {
        return self.pos - (self.bits >> 3)
    }

    /** The next `n` bits (at most 16) as a number. */
    mutating func take(_ n: Int) throws -> Int {
        while self.bits < n {
            if self.pos >= self.stop {
                throw IOException(JZip.TRUNCATED)
            }
            if self.pos < self.end {
                self.hold += Int(self.data[self.pos]) << self.bits
            }
            self.pos += 1
            self.bits += 8
        }
        let v = self.hold & ((1 << n) - 1)
        self.hold = self.hold >> n
        self.bits -= n
        return v
    }

    func tooMuch() -> IOException {
        return IOException("The data gives more than " + String(self.limit) + " bytes when it is decompressed")
    }

    mutating func run() throws {
        let room = Swift.min(Swift.max(self.end - self.pos, 16), 16777216) * 4
        self.out = [UInt8](repeating: 0, count: Swift.min(room, Swift.max(self.limit, 0)) + 300)
        var last = false
        while !last {
            last = try self.take(1) == 1
            let type = try self.take(2)
            if type == 0 {
                try self.stored()
            } else if type == 1 {
                try self.codes(ZipInflater.FIXED_LITERALS, ZipInflater.FIXED_DISTANCES)
            } else if type == 2 {
                try self.dynamic()
            } else {
                throw IOException("invalid block type")
            }
        }
        self.out.removeLast(self.out.count - self.size)
    }

    mutating func stored() throws {
        // from the next whole byte on
        _ = try self.take(self.bits & 7)
        let len = try self.take(16)
        let check = try self.take(16)
        if len + check != 65535 {
            throw IOException("invalid stored block lengths")
        }
        // bytes that were read ahead into the bits go back
        self.pos -= self.bits >> 3
        self.hold = 0
        self.bits = 0
        if len > self.stop - self.pos {
            throw IOException(JZip.TRUNCATED)
        }
        if len > self.limit - self.size {
            throw self.tooMuch()
        }
        self.out.removeLast(self.out.count - self.size)
        let present = Swift.max(0, Swift.min(len, self.end - self.pos))
        if present > 0 {
            self.out.append(contentsOf: self.data[self.pos..<(self.pos + present)])
        }
        for _ in present..<len {
            // padding
            self.out.append(0)
        }
        self.pos += len
        self.size += len
    }

    mutating func dynamic() throws {
        let literals = try self.take(5) + 257
        let distances = try self.take(5) + 1
        let lengths = try self.take(4) + 4
        if literals > 286 || distances > 30 {
            throw IOException("too many length or distance symbols")
        }
        var lens = [Int](repeating: 0, count: 19)
        for i in 0..<lengths {
            lens[JZip.CODE_ORDER[i]] = try self.take(3)
        }
        let code = ZipCode(lens, 0, 19)
        if code.left != 0 {
            throw IOException("invalid code lengths set")
        }
        lens = [Int](repeating: 0, count: literals + distances)
        var i = 0
        while i < lens.count {
            // one bit at a time: these are few
            var have = 0
            var word = 0
            var found = -2
            while found == -2 {
                word += try self.take(1) << have
                have += 1
                found = code.slow(word, have)
            }
            if found < 0 {
                throw IOException("invalid code lengths set")
            }
            let sym = found >> 4
            if sym < 16 {
                lens[i] = sym
                i += 1
                continue
            }
            var value = 0
            var times = 0
            if sym == 16 {
                if i == 0 {
                    throw IOException("invalid bit length repeat")
                }
                value = lens[i - 1]
                times = try self.take(2) + 3
            } else if sym == 17 {
                times = try self.take(3) + 3
            } else {
                times = try self.take(7) + 11
            }
            if times > lens.count - i {
                throw IOException("invalid bit length repeat")
            }
            for _ in 0..<times {
                lens[i] = value
                i += 1
            }
        }
        if lens[256] == 0 {
            throw IOException("invalid code -- missing end-of-block")
        }
        let literalCode = ZipCode(lens, 0, literals)
        if literalCode.left < 0 || (literalCode.left > 0 && literalCode.longest != 1) {
            throw IOException("invalid literal/lengths set")
        }
        // a block without repetitions may have no distance code, or one of a single bit
        let distanceCode = ZipCode(lens, literals, literals + distances)
        if distanceCode.left < 0 || (distanceCode.left > 0 && distanceCode.longest > 1) {
            throw IOException("invalid distances set")
        }
        try self.codes(literalCode, distanceCode)
    }

    /** The symbols of a block, to its end. The state is held in local variables for speed. */
    mutating func codes(_ literals: ZipCode, _ distances: ZipCode) throws {
        let data = self.data
        let end = self.end
        let limit = self.limit
        let literalFast = literals.fast
        let distanceFast = distances.fast
        let lengthBase = JZip.LENGTH_BASE
        let lengthExtra = JZip.LENGTH_EXTRA
        let distanceBase = JZip.DISTANCE_BASE
        let distanceExtra = JZip.DISTANCE_EXTRA
        var pos = self.pos
        let stop = self.stop
        var hold = self.hold
        var bits = self.bits
        var size = self.size
        // taken out of self, so that it is not copied when it is written to
        var out = self.out
        self.out = []
        while true {
            while bits < 15 && pos < stop {
                if pos < end {
                    hold += Int(data[pos]) << bits
                }
                pos += 1
                bits += 8
            }
            var entry = literalFast[hold & 1023]
            if entry == 0 {
                entry = literals.slow(hold, bits)
                if entry == -1 {
                    throw IOException("invalid literal/length code")
                }
            }
            if entry < 0 || (entry & 15) > bits {
                throw IOException(JZip.TRUNCATED)
            }
            hold = hold >> (entry & 15)
            bits -= entry & 15
            let sym = entry >> 4
            if size + 258 > out.count {
                out.append(contentsOf: [UInt8](repeating: 0, count: out.count + 65536))
            }
            if sym < 256 {
                if size >= limit {
                    throw self.tooMuch()
                }
                out[size] = UInt8(sym)
                size += 1
                continue
            }
            if sym == 256 {
                break
            }
            if sym > 285 {
                throw IOException("invalid literal/length code")
            }
            while bits < 20 && pos < stop {
                if pos < end {
                    hold += Int(data[pos]) << bits
                }
                pos += 1
                bits += 8
            }
            var extra = lengthExtra[sym - 257]
            if extra > bits {
                throw IOException(JZip.TRUNCATED)
            }
            let len = lengthBase[sym - 257] + (hold & ((1 << extra) - 1))
            hold = hold >> extra
            bits -= extra
            entry = distanceFast[hold & 1023]
            if entry == 0 {
                entry = distances.slow(hold, bits)
                if entry == -1 {
                    throw IOException("invalid distance code")
                }
            }
            if entry < 0 || (entry & 15) > bits {
                throw IOException(JZip.TRUNCATED)
            }
            hold = hold >> (entry & 15)
            bits -= entry & 15
            let far = entry >> 4
            if far > 29 {
                throw IOException("invalid distance code")
            }
            while bits < 13 && pos < stop {
                if pos < end {
                    hold += Int(data[pos]) << bits
                }
                pos += 1
                bits += 8
            }
            extra = distanceExtra[far]
            if extra > bits {
                throw IOException(JZip.TRUNCATED)
            }
            let distance = distanceBase[far] + (hold & ((1 << extra) - 1))
            hold = hold >> extra
            bits -= extra
            if distance > size {
                throw IOException("invalid distance too far back")
            }
            if len > limit - size {
                throw self.tooMuch()
            }
            for _ in 0..<len {
                out[size] = out[size - distance]
                size += 1
            }
        }
        self.pos = pos
        self.hold = hold
        self.bits = bits
        self.size = size
        self.out = out
    }
}

/** Deflate: repetitions are found through chains of places with the same three bytes; each block is written in the shortest of the three ways. */
private struct ZipDeflater {
    let data: [UInt8]
    var out: [UInt8] = []
    var hold: Int = 0
    var bits: Int = 0
    /** The block so far: a byte, or 512 times the distance plus the length of a repetition. */
    var tokens: [Int] = []
    var literalUse: [Int] = [Int](repeating: 0, count: 286)
    var distanceUse: [Int] = [Int](repeating: 0, count: 30)

    static let WINDOW: Int = 32768
    static let BLOCK: Int = 32768
    /** How many earlier places are tried at most. */
    static let TRIES: Int = 64
    static let LENGTH_SYMBOL: [Int] = ZipDeflater.makeSymbols(JZip.LENGTH_BASE, 259)
    static let DISTANCE_SYMBOL: [Int] = ZipDeflater.makeSymbols(JZip.DISTANCE_BASE, 32769)

    init(_ data: [UInt8]) {
        self.data = data
    }

    static func hash(_ a: UInt8, _ b: UInt8, _ c: UInt8) -> Int {
        let high: Int = Int(a) * 1024
        let middle: Int = Int(b) * 32
        return (high ^ middle ^ Int(c)) & 32767
    }

    /** For each value below `n` the symbol whose range it lies in. */
    static func makeSymbols(_ base: [Int], _ n: Int) -> [Int] {
        var out = [Int](repeating: 0, count: n)
        var sym = 0
        for v in 0..<n {
            while sym + 1 < base.count && base[sym + 1] <= v {
                sym += 1
            }
            out[v] = sym
        }
        return out
    }

    mutating func put(_ value: Int, _ n: Int) {
        self.hold += value << self.bits
        self.bits += n
        while self.bits >= 8 {
            self.out.append(UInt8(self.hold & 255))
            self.hold = self.hold >> 8
            self.bits -= 8
        }
    }

    mutating func run() {
        let data = self.data
        let n = data.count
        let mask = ZipDeflater.WINDOW - 1
        let lengthSymbol = ZipDeflater.LENGTH_SYMBOL
        let distanceSymbol = ZipDeflater.DISTANCE_SYMBOL
        self.out.reserveCapacity(n / 3 + 64)
        self.tokens.reserveCapacity(ZipDeflater.BLOCK)
        // the last place of each hash of three bytes, and for each place the one before it
        var head = [Int](repeating: -1, count: 32768)
        var before = [Int](repeating: -1, count: ZipDeflater.WINDOW)
        var blockStart = 0
        var i = 0
        while i < n {
            var best = 2
            var distance = 0
            if i + 2 < n {
                let h = ZipDeflater.hash(data[i], data[i + 1], data[i + 2])
                let longest = Swift.min(258, n - i)
                var at = head[h]
                var tries = ZipDeflater.TRIES
                while at >= 0 && i - at <= ZipDeflater.WINDOW && tries > 0 {
                    if best < longest && data[at + best] == data[i + best] && data[at] == data[i] {
                        var len = 0
                        while len < longest && data[at + len] == data[i + len] {
                            len += 1
                        }
                        if len > best {
                            best = len
                            distance = i - at
                        }
                    }
                    if best >= 130 || best >= longest {
                        break
                    }
                    let earlier = before[at & mask]
                    // an entry that was written over leads to a later place: the chain ends
                    if earlier >= at {
                        break
                    }
                    at = earlier
                    tries -= 1
                }
            }
            var step = 1
            if distance > 0 {
                self.tokens.append(distance * 512 + best)
                self.literalUse[257 + lengthSymbol[best]] += 1
                self.distanceUse[distanceSymbol[distance]] += 1
                step = best
            } else {
                self.tokens.append(Int(data[i]))
                self.literalUse[Int(data[i])] += 1
            }
            let stop = i + step
            while i < stop {
                if i + 2 < n {
                    let h = ZipDeflater.hash(data[i], data[i + 1], data[i + 2])
                    before[i & mask] = head[h]
                    head[h] = i
                }
                i += 1
            }
            if self.tokens.count >= ZipDeflater.BLOCK && i < n {
                self.block(blockStart, i, false)
                blockStart = i
            }
        }
        self.block(blockStart, n, true)
        if self.bits > 0 {
            self.out.append(UInt8(self.hold & 255))
            self.hold = 0
            self.bits = 0
        }
    }

    /** Writes the tokens gathered so far, which stand for the bytes `from..<to`. */
    mutating func block(_ from: Int, _ to: Int, _ last: Bool) {
        self.literalUse[256] += 1
        let literalLens = ZipDeflater.codeLengths(self.literalUse, 15)
        let distanceLens = ZipDeflater.codeLengths(self.distanceUse, 15)
        var literals = 286
        while literals > 257 && literalLens[literals - 1] == 0 {
            literals -= 1
        }
        var distances = 30
        while distances > 1 && distanceLens[distances - 1] == 0 {
            distances -= 1
        }
        // the code lengths, runs of the same length shortened: 32 times the extra bits plus the symbol
        var lens: [Int] = []
        lens.append(contentsOf: literalLens[0..<literals])
        lens.append(contentsOf: distanceLens[0..<distances])
        var runs: [Int] = []
        var runUse = [Int](repeating: 0, count: 19)
        var i = 0
        while i < lens.count {
            let value = lens[i]
            var same = 1
            while i + same < lens.count && lens[i + same] == value {
                same += 1
            }
            i += same
            if value != 0 {
                runs.append(value)
                runUse[value] += 1
                same -= 1
            }
            while same >= 3 {
                if value != 0 {
                    let k = Swift.min(same, 6)
                    runs.append((k - 3) * 32 + 16)
                    runUse[16] += 1
                    same -= k
                } else if same <= 10 {
                    runs.append((same - 3) * 32 + 17)
                    runUse[17] += 1
                    same = 0
                } else {
                    let k = Swift.min(same, 138)
                    runs.append((k - 11) * 32 + 18)
                    runUse[18] += 1
                    same -= k
                }
            }
            while same > 0 {
                runs.append(value)
                runUse[value] += 1
                same -= 1
            }
        }
        let runLens = ZipDeflater.codeLengths(runUse, 7)
        var orders = 19
        while orders > 4 && runLens[JZip.CODE_ORDER[orders - 1]] == 0 {
            orders -= 1
        }

        // how many bits each way takes
        var dynamicSize = 14 + orders * 3
        for sym in 0..<19 {
            let extra = sym == 16 ? 2 : (sym == 17 ? 3 : (sym == 18 ? 7 : 0))
            dynamicSize += runUse[sym] * (runLens[sym] + extra)
        }
        var fixedSize = 0
        for sym in 0..<286 {
            let extra = sym > 256 ? JZip.LENGTH_EXTRA[sym - 257] : 0
            dynamicSize += self.literalUse[sym] * (literalLens[sym] + extra)
            fixedSize += self.literalUse[sym] * (JZip.FIXED_LENGTHS[sym] + extra)
        }
        for sym in 0..<30 {
            let extra = JZip.DISTANCE_EXTRA[sym]
            dynamicSize += self.distanceUse[sym] * (distanceLens[sym] + extra)
            fixedSize += self.distanceUse[sym] * (5 + extra)
        }
        let storedSize = (to - from) * 8 + ((to - from) / 65535 + 1) * 40

        if to > from && storedSize < Swift.min(dynamicSize, fixedSize) {
            self.stored(from, to, last)
        } else if fixedSize <= dynamicSize {
            self.put((last ? 1 : 0) + 2, 3)
            self.symbols(JZip.FIXED_LENGTHS, JZip.FIXED_DISTANCES)
        } else {
            self.put((last ? 1 : 0) + 4, 3)
            self.put(literals - 257, 5)
            self.put(distances - 1, 5)
            self.put(orders - 4, 4)
            for k in 0..<orders {
                self.put(runLens[JZip.CODE_ORDER[k]], 3)
            }
            let runCodes = ZipDeflater.codesOf(runLens)
            for run in runs {
                let sym = run & 31
                self.put(runCodes[sym], runLens[sym])
                if sym >= 16 {
                    self.put(run >> 5, sym == 16 ? 2 : (sym == 17 ? 3 : 7))
                }
            }
            self.symbols(literalLens, distanceLens)
        }
        self.tokens.removeAll(keepingCapacity: true)
        self.literalUse = [Int](repeating: 0, count: 286)
        self.distanceUse = [Int](repeating: 0, count: 30)
    }

    private mutating func stored(_ from: Int, _ to: Int, _ last: Bool) {
        var at = from
        while at < to {
            let len = Swift.min(to - at, 65535)
            self.put(last && at + len == to ? 1 : 0, 3)
            if self.bits > 0 {
                self.put(0, 8 - self.bits)
            }
            self.put(len, 16)
            self.put(65535 - len, 16)
            self.out.append(contentsOf: self.data[at..<(at + len)])
            at += len
        }
    }

    private mutating func symbols(_ literalLens: [Int], _ distanceLens: [Int]) {
        let literalCodes = ZipDeflater.codesOf(literalLens)
        let distanceCodes = ZipDeflater.codesOf(distanceLens)
        let lengthSymbol = ZipDeflater.LENGTH_SYMBOL
        let distanceSymbol = ZipDeflater.DISTANCE_SYMBOL
        let tokens = self.tokens
        for token in tokens {
            if token < 512 {
                self.put(literalCodes[token], literalLens[token])
                continue
            }
            let len = token & 511
            let distance = token >> 9
            let l = lengthSymbol[len]
            self.put(literalCodes[257 + l], literalLens[257 + l])
            self.put(len - JZip.LENGTH_BASE[l], JZip.LENGTH_EXTRA[l])
            let d = distanceSymbol[distance]
            self.put(distanceCodes[d], distanceLens[d])
            self.put(distance - JZip.DISTANCE_BASE[d], JZip.DISTANCE_EXTRA[d])
        }
        self.put(literalCodes[256], literalLens[256])
    }

    /** The codes of the symbols by their lengths, the first bit lowest, as they are written. */
    static func codesOf(_ lens: [Int]) -> [Int] {
        var count = [Int](repeating: 0, count: 17)
        for len in lens {
            count[len] += 1
        }
        count[0] = 0
        var next = [Int](repeating: 0, count: 17)
        for len in 1..<16 {
            next[len + 1] = (next[len] + count[len]) * 2
        }
        var out = [Int](repeating: 0, count: lens.count)
        for i in 0..<lens.count {
            let len = lens[i]
            if len > 0 {
                out[i] = ZipCode.reversed(next[len], len)
                next[len] += 1
            }
        }
        return out
    }

    /** The lengths of the Huffman codes for symbols used so often, none above `limit`. At least two symbols get a code. */
    static func codeLengths(_ use: [Int], _ limit: Int) -> [Int] {
        var weight = use
        var used = 0
        for w in weight where w > 0 {
            used += 1
        }
        var fill = 0
        while used < 2 {
            if weight[fill] == 0 {
                weight[fill] = 1
                used += 1
            }
            fill += 1
        }
        while true {
            // the symbols by their weight: 512 times the weight plus the symbol
            var leaves: [Int] = []
            for i in 0..<weight.count {
                if weight[i] > 0 {
                    leaves.append(weight[i] * 512 + i)
                }
            }
            leaves.sort()
            let m = leaves.count
            let nodes = 2 * m - 1
            var w = [Int](repeating: 0, count: nodes)
            var parent = [Int](repeating: 0, count: nodes)
            for i in 0..<m {
                w[i] = leaves[i] >> 9
            }
            // the two lightest are joined, again and again; joined ones come out in the order of their weight
            var leaf = 0
            var joined = m
            for k in m..<nodes {
                for _ in 0..<2 {
                    var pick = joined
                    if leaf < m && (joined >= k || w[leaf] <= w[joined]) {
                        pick = leaf
                        leaf += 1
                    } else {
                        joined += 1
                    }
                    w[k] += w[pick]
                    parent[pick] = k
                }
            }
            var depth = [Int](repeating: 0, count: nodes)
            var out = [Int](repeating: 0, count: weight.count)
            var longest = 0
            var k = nodes - 2
            while k >= 0 {
                depth[k] = depth[parent[k]] + 1
                if k < m {
                    out[leaves[k] & 511] = depth[k]
                    longest = Swift.max(longest, depth[k])
                }
                k -= 1
            }
            if longest <= limit {
                return out
            }
            // too long: the weights are brought closer together
            for i in 0..<weight.count {
                weight[i] = (weight[i] + 1) / 2
            }
        }
    }
}
