import Foundation

// Old Excel workbooks (.xls): the compound file that holds the workbook, and the records of the
// workbook. The Java program takes this from its library (Apache POI 5.3); here is what that library
// does with a file up to the cells that the importer asks for, with the messages it gives for
// files that are damaged, encrypted or of another kind. Every number in such a file comes from
// outside: each place is checked before it is read.

// ---------------------------------------------------------------------------------- compound file

/** Marks the sectors that a chain has used, so that a chain that runs in a circle ends. */
private final class BiffSectors {
    private let count: Int
    private var used: Set<Int> = Set<Int>()

    init(_ size: Int, _ sectorSize: Int) {
        self.count = (size + sectorSize - 1) / sectorSize
    }

    func claim(_ sector: Int) throws {
        if sector >= self.count {
            return
        }
        if sector < 0 {
            throw IndexOutOfBoundsException("Index " + String(sector) + " out of bounds for length " + String(self.count))
        }
        if self.used.contains(sector) {
            throw IllegalStateException("Potential loop detected - Block " + String(sector)
                + " was already claimed but was just requested again")
        }
        self.used.insert(sector)
    }
}

/** A stream or a folder in a compound file. */
final class BiffEntry {
    let name: String
    /** 1 folder, 2 stream, 5 the root. */
    let type: Int
    let previous: Int
    let next: Int
    let child: Int
    let start: Int
    let size: Int
    /** What stands in the folder, in the order in which it is found. */
    let children: JList<BiffEntry> = JList<BiffEntry>()
    let childNames: JSet<String> = JSet<String>()

    init(_ name: String, _ type: Int, _ previous: Int, _ next: Int, _ child: Int, _ start: Int, _ size: Int) {
        self.name = name
        self.type = type
        self.previous = previous
        self.next = next
        self.child = child
        self.start = start
        self.size = size
    }

    func isFolder() -> Bool {
        return self.type != 2
    }
}

/** The bytes of a stream, as far as they can be found, and what is wrong with the rest. */
final class BiffStream {
    let bytes: [UInt8]
    /** The length that the folder states; more than there are bytes when the chain is broken. */
    let size: Int
    let failure: JException?

    init(_ bytes: [UInt8], _ size: Int, _ failure: JException?) {
        self.bytes = bytes
        self.size = size
        self.failure = failure
    }
}

/** A folder whose entries are being collected. */
private final class BiffFolder {
    let entry: BiffEntry
    var waiting: [BiffEntry?] = []

    init(_ entry: BiffEntry) {
        self.entry = entry
    }
}

/** Reads a compound file (OLE2): a small file system in a file, of sectors that are chained by a table. */
final class CompoundFile {
    private static let END_OF_CHAIN: Int = -2
    private static let UNUSED: Int = -1

    private let data: [UInt8]
    private var sectorSize: Int = 512
    private var perSector: Int = 128
    /** Where the sectors of the table of sectors start in the file, and those of the table of small sectors. */
    private let tables: JList<Int> = JList<Int>()
    private let smallTables: JList<Int> = JList<Int>()
    private let entries: JList<BiffEntry?> = JList<BiffEntry?>()
    private var rootEntry: BiffEntry?
    // the sectors of the stream that holds the small sectors, as far as they were needed
    private var smallSectors: [Int] = []
    private var smallNext: Int = 0
    private var smallGuard: BiffSectors = BiffSectors(0, 512)

    /** Opens a file whose signature has been checked. */
    init(_ file: [UInt8]) throws {
        var all: [UInt8] = file
        while all.count < 512 {
            all.append(0)
        }
        // the largest file that the table of sectors can describe; what lies beyond it is not read
        let shift: Int = Int(all[30])
        let size: Int = shift == 12 ? 4096 : 512
        if shift != 12 && shift != 9 {
            let shown: Int = shift > 127 ? shift - 256 : shift
            throw IOException("Unsupported blocksize  (2^" + String(shown) + "). Expected 2^9 or 2^12.")
        }
        let tableCount: Int = CompoundFile.int32(all, 0x2C)
        if tableCount <= 0 {
            throw IOException("Illegal block count; minimum count is 1, got " + String(tableCount) + " instead")
        }
        if tableCount > 65535 {
            throw IOException("Block count " + String(tableCount) + " is too high. POI maximum is 65535.")
        }
        let largest: Int = (1 + tableCount * (size / 4)) * size
        if largest > 2147483647 {
            throw IllegalArgumentException("Unable read a >2gb file via an InputStream")
        }
        if largest > 250000000 {
            throw IllegalStateException(CompoundFile.tooLarge(largest, 250000000))
        }
        if all.count > largest {
            all = [UInt8](all[0..<largest])
        }
        self.data = all
        self.sectorSize = size
        self.perSector = size / 4
        try self.open(tableCount)
    }

    static func tooLarge(_ length: Int, _ limit: Int) -> String {
        return "Tried to allocate an array of length " + Py.grouped(length)
            + ", but the maximum length for this record type is " + Py.grouped(limit) + ".\n"
            + "If the file is not corrupt and not large, please open an issue on bugzilla to request \n"
            + "increasing the maximum allowable size for this record type.\n"
            + "You can set a higher override value with IOUtils.setByteArrayMaxOverride()"
    }

    /** A number of four bytes; 0 where the bytes end, which the callers rule out. */
    private static func int32(_ b: [UInt8], _ at: Int) -> Int {
        if at < 0 || at > b.count - 4 {
            return 0
        }
        let low: Int = Int(b[at]) + Int(b[at + 1]) * 256
        let high: Int = Int(b[at + 2]) + Int(b[at + 3]) * 256
        let v: Int = low + high * 65536
        return v > 2147483647 ? v - 4294967296 : v
    }

    // ------------------------------------------------------------------ sectors
    /** Where a sector starts in the file. */
    private func sectorStart(_ sector: Int) throws -> Int {
        let at: Int = (sector + 1) * self.sectorSize
        if at < 0 || at >= self.data.count {
            throw IndexOutOfBoundsException("Block " + String(sector) + " not found")
        }
        return at
    }

    /** A sector that holds numbers; it must be whole. */
    private func tableStart(_ sector: Int) throws -> Int {
        let at: Int = try self.sectorStart(sector)
        if at + self.sectorSize > self.data.count {
            throw IllegalStateException("BufferUnderflowException")
        }
        return at
    }

    private func following(_ list: JList<Int>, _ sector: Int) throws -> Int {
        let table: Int = try list.getChecked(sector / self.perSector)
        return CompoundFile.int32(self.data, table + (sector % self.perSector) * 4)
    }

    private func open(_ tableCount: Int) throws {
        let used = BiffSectors(self.data.count, self.sectorSize)
        let inHeader: Int = tableCount < 109 ? tableCount : 109
        var i: Int = 0
        while i < inHeader {
            try self.addTable(CompoundFile.int32(self.data, 0x4C + i * 4), used)
            i += 1
        }
        // further sectors of the table are listed in a chain of sectors of their own
        var rest: Int = tableCount - inHeader
        var at: Int = CompoundFile.int32(self.data, 0x44)
        let lists: Int = CompoundFile.int32(self.data, 0x48)
        i = 0
        while i < lists {
            try used.claim(at)
            let start: Int = try self.tableStart(at)
            at = CompoundFile.int32(self.data, start + (self.perSector - 1) * 4)
            let here: Int = rest < self.perSector - 1 ? rest : self.perSector - 1
            var k: Int = 0
            while k < here {
                let table: Int = CompoundFile.int32(self.data, start + k * 4)
                if table == CompoundFile.UNUSED || table == CompoundFile.END_OF_CHAIN {
                    break
                }
                try self.addTable(table, used)
                k += 1
            }
            rest -= here
            i += 1
        }

        try self.readEntries(CompoundFile.int32(self.data, 0x30))
        let top: BiffEntry = try self.root()
        self.smallGuard = BiffSectors(self.data.count, self.sectorSize)
        self.smallNext = top.start

        // the table of small sectors
        at = CompoundFile.int32(self.data, 0x3C)
        let smallCount: Int = CompoundFile.int32(self.data, 0x40)
        i = 0
        while i < smallCount && at != CompoundFile.END_OF_CHAIN {
            try used.claim(at)
            self.smallTables.add(try self.tableStart(at))
            at = try self.following(self.tables, at)
            i += 1
        }
    }

    private func addTable(_ sector: Int, _ used: BiffSectors) throws {
        try used.claim(sector)
        self.tables.add(try self.tableStart(sector))
    }

    // ------------------------------------------------------------------ folders
    private func readEntries(_ first: Int) throws {
        if first == CompoundFile.END_OF_CHAIN {
            throw IllegalStateException("Can't read from a new stream before it has been written to")
        }
        let used = BiffSectors(self.data.count, self.sectorSize)
        var at: Int = first
        while at != CompoundFile.END_OF_CHAIN {
            try used.claim(at)
            let start: Int = try self.sectorStart(at)
            at = try self.following(self.tables, at)
            var offset: Int = 0
            while offset < self.sectorSize {
                self.entries.add(try self.readEntry(start + offset))
                offset += 128
            }
        }
        guard let top: BiffEntry = try self.entries.getChecked(0) else {
            throw IllegalStateException("Invalid format, cannot convert property null to RootProperty")
        }
        if !top.isFolder() {
            throw IOException("Invalid format, cannot convert property " + top.name + " to DirectoryProperty")
        }
        try self.collect(top)
        self.rootEntry = top
    }

    /** One entry of 128 bytes; bytes beyond the end of the file are zero. Nil for an entry that is not used. */
    private func readEntry(_ start: Int) throws -> BiffEntry? {
        var raw: [UInt8] = []
        var i: Int = 0
        while i < 128 {
            let at: Int = start + i
            raw.append(at < self.data.count ? self.data[at] : 0)
            i += 1
        }
        let type: Int = Int(raw[0x42])
        if type != 1 && type != 2 && type != 5 {
            return nil
        }
        var nameBytes: Int = Int(raw[0x40]) + Int(raw[0x41]) * 256
        if nameBytes > 32767 {
            nameBytes = 0
        }
        let length: Int = nameBytes / 2 - 1
        if length > 64 {
            throw IndexOutOfBoundsException("Index 128 out of bounds for length 128")
        }
        var units: [UInt16] = []
        i = 0
        while i < length {
            units.append(UInt16(Int(raw[i * 2]) + Int(raw[i * 2 + 1]) * 256))
            i += 1
        }
        let name: String = String(decoding: units, as: UTF16.self)
        let previous: Int = CompoundFile.int32(raw, 0x44)
        let next: Int = CompoundFile.int32(raw, 0x48)
        let child: Int = CompoundFile.int32(raw, 0x4C)
        let first: Int = CompoundFile.int32(raw, 0x74)
        let size: Int = CompoundFile.int32(raw, 0x78)
        return BiffEntry(name, type, previous, next, child, first, size)
    }

    /**
     * Finds what stands in each folder. The entries of a folder form a tree; a tree that runs in
     * a circle ends at the first name that comes twice.
     */
    private func collect(_ top: BiffEntry) throws {
        var way: [BiffFolder] = []
        if let first: BiffFolder = try self.folder(top) {
            way.append(first)
        }
        while !way.isEmpty {
            let folder: BiffFolder = way[way.count - 1]
            if folder.waiting.isEmpty {
                way.removeLast()
                continue
            }
            let taken: BiffEntry? = folder.waiting.removeLast()
            guard let entry: BiffEntry = taken else {
                continue
            }
            if folder.entry.childNames.contains(entry.name) {
                throw IOException("Duplicate name \"" + entry.name + "\"")
            }
            folder.entry.childNames.add(entry.name)
            folder.entry.children.add(entry)
            if self.inRange(entry.previous) {
                folder.waiting.append(try self.entries.getChecked(entry.previous))
            }
            if self.inRange(entry.next) {
                folder.waiting.append(try self.entries.getChecked(entry.next))
            }
            if entry.isFolder() {
                if let below: BiffFolder = try self.folder(entry) {
                    way.append(below)
                }
            }
        }
    }

    private func folder(_ entry: BiffEntry) throws -> BiffFolder? {
        if entry.child == -1 {
            return nil
        }
        let out = BiffFolder(entry)
        out.waiting.append(try self.entries.getChecked(entry.child))
        return out
    }

    private func inRange(_ index: Int) -> Bool {
        return index >= 0 && index < self.entries.size()
    }

    /** The root folder. */
    func root() throws -> BiffEntry {
        guard let top: BiffEntry = self.rootEntry else {
            throw IllegalStateException("Invalid format, cannot convert property null to RootProperty")
        }
        if top.type != 5 {
            throw IllegalStateException("Invalid format, cannot convert property " + top.name + " to RootProperty")
        }
        return top
    }

    // ------------------------------------------------------------------ streams
    /** The content of a stream. A chain that is broken is reported when the bytes behind the break are read. */
    func read(_ entry: BiffEntry) throws -> BiffStream {
        if !entry.isFolder() {
            var out: [UInt8] = []
            var failure: JException? = nil
            do {
                if entry.size > 0 && entry.size < 4096 {
                    try self.readSmall(entry, &out)
                } else if entry.size > 0 {
                    try self.readLarge(entry, &out)
                }
            } catch let e as JException {
                failure = e
            }
            if entry.size >= 0 && out.count > entry.size {
                out = [UInt8](out[0..<entry.size])
            }
            return BiffStream(out, entry.size, failure)
        }
        throw IOException("Entry '" + entry.name + "' is not a DocumentEntry")
    }

    private func readLarge(_ entry: BiffEntry, _ out: inout [UInt8]) throws {
        var at: Int = entry.start
        if at == CompoundFile.END_OF_CHAIN {
            throw IllegalStateException("Can't read from a new stream before it has been written to")
        }
        let used = BiffSectors(self.data.count, self.sectorSize)
        while out.count < entry.size {
            if at == CompoundFile.END_OF_CHAIN {
                throw NoSuchElementException("Can't read past the end of the stream")
            }
            try used.claim(at)
            let start: Int = try self.sectorStart(at)
            at = try self.following(self.tables, at)
            let stop: Int = Swift.min(start + self.sectorSize, self.data.count)
            out.append(contentsOf: self.data[start..<stop])
        }
    }

    /** Streams below 4096 bytes stand in sectors of 64 bytes inside a stream of the root folder. */
    private func readSmall(_ entry: BiffEntry, _ out: inout [UInt8]) throws {
        var at: Int = entry.start
        if at == CompoundFile.END_OF_CHAIN {
            throw IllegalStateException("Can't read from a new stream before it has been written to")
        }
        let top: BiffEntry = try self.root()
        if top.size < 0 {
            throw IllegalArgumentException("Cannot create a ChainLoopDetector with negative size, but had: " + String(top.size))
        }
        let used = BiffSectors(top.size, 64)
        while out.count < entry.size {
            if at == CompoundFile.END_OF_CHAIN {
                throw NoSuchElementException("Can't read past the end of the stream")
            }
            try used.claim(at)
            let start: Int = try self.smallStart(at)
            at = try self.following(self.smallTables, at)
            out.append(contentsOf: self.data[start..<(start + 64)])
        }
    }

    /** Where a small sector starts in the file. */
    private func smallStart(_ sector: Int) throws -> Int {
        let place: Int = jInt32(sector * 64)
        let number: Int = place / self.sectorSize
        while self.smallSectors.count <= number || self.smallSectors.isEmpty {
            if self.smallNext == CompoundFile.END_OF_CHAIN {
                if self.smallSectors.isEmpty {
                    throw IllegalStateException("Can't read from a new stream before it has been written to")
                }
                throw NoSuchElementException("Can't read past the end of the stream")
            }
            let at: Int = self.smallNext
            try self.smallGuard.claim(at)
            self.smallNext = try self.following(self.tables, at)
            self.smallSectors.append(at)
        }
        let start: Int = try self.sectorStart(self.smallSectors[number < 0 ? 0 : number])
        let stop: Int = Swift.min(start + self.sectorSize, self.data.count)
        let from: Int = start + place % self.sectorSize
        if from > stop {
            throw IllegalArgumentException("newPosition > limit: (" + String(from) + " > " + String(stop) + ")")
        }
        if from < 0 {
            throw IllegalArgumentException("newPosition < 0: (" + String(from) + " < 0)")
        }
        if from + 64 > stop {
            throw IllegalArgumentException("newLimit > capacity: (64 > " + String(stop - from) + ")")
        }
        return from
    }
}

// ---------------------------------------------------------------------------------- decryption

/**
 * Reads workbooks that Excel encrypted without a password of the user: it then uses one that is
 * known to every program. Any other password is refused.
 */
private enum BiffCrypto {
    static let PASSWORD: String = "VelvetSweatshop"
    /** What the oldest method (XOR) makes of that password: the key, the check of the password, the array. */
    static let XOR_KEY: Int = 0xB359
    static let XOR_VERIFIER: Int = 0x9A0A
    static let XOR_ARRAY: [UInt8] = [
        0x3C, 0x5B, 0xD4, 0x17, 0xF0, 0x1F, 0x28, 0x13, 0xF0, 0x4B, 0xB4, 0x03, 0xC4, 0x73, 0xA4, 0x20
    ]

    private static let SHIFTS: [Int] = [7, 12, 17, 22, 5, 9, 14, 20, 4, 11, 16, 23, 6, 10, 15, 21]

    /** The lowest 32 bits. */
    private static func low32(_ v: Int) -> Int {
        return v & 0xFFFFFFFF
    }

    private static func rotate32(_ v: Int, _ n: Int) -> Int {
        return ((v << n) | (v >> (32 - n))) & 0xFFFFFFFF
    }

    // PORT: helper; Java's `MessageDigest.getInstance("MD5")`
    static func md5(_ bytes: [UInt8]) -> [UInt8] {
        var message: [UInt8] = bytes
        message.append(0x80)
        while message.count % 64 != 56 {
            message.append(0)
        }
        var bits: Int = bytes.count * 8
        var i: Int = 0
        while i < 8 {
            message.append(UInt8(bits % 256))
            bits = bits / 256
            i += 1
        }
        var constants: [Int] = []
        i = 1
        while i <= 64 {
            constants.append(Int(abs(sin(Double(i))) * 4294967296.0))
            i += 1
        }
        var a0: Int = 0x67452301
        var b0: Int = 0xEFCDAB89
        var c0: Int = 0x98BADCFE
        var d0: Int = 0x10325476
        var block: Int = 0
        while block < message.count {
            var words: [Int] = []
            i = 0
            while i < 16 {
                let at: Int = block + i * 4
                let low: Int = Int(message[at]) + Int(message[at + 1]) * 256
                let high: Int = Int(message[at + 2]) + Int(message[at + 3]) * 256
                words.append(low + high * 65536)
                i += 1
            }
            var a: Int = a0
            var b: Int = b0
            var c: Int = c0
            var d: Int = d0
            i = 0
            while i < 64 {
                var f: Int = 0
                var g: Int = 0
                if i < 16 {
                    f = low32((b & c) | (~b & d))
                    g = i
                } else if i < 32 {
                    f = low32((d & b) | (~d & c))
                    g = (5 * i + 1) % 16
                } else if i < 48 {
                    f = low32(b ^ c ^ d)
                    g = (3 * i + 5) % 16
                } else {
                    f = low32(c ^ (b | low32(~d)))
                    g = (7 * i) % 16
                }
                let sum: Int = low32(f + a + constants[i] + words[g])
                let shift: Int = SHIFTS[(i / 16) * 4 + i % 4]
                a = d
                d = c
                c = b
                b = low32(b + rotate32(sum, shift))
                i += 1
            }
            a0 = low32(a0 + a)
            b0 = low32(b0 + b)
            c0 = low32(c0 + c)
            d0 = low32(d0 + d)
            block += 64
        }
        var out: [UInt8] = []
        for word in [a0, b0, c0, d0] {
            out.append(contentsOf: bytes32(word))
        }
        return out
    }

    /** Four bytes, lowest first. */
    static func bytes32(_ v: Int) -> [UInt8] {
        let low: Int = v % 65536
        let high: Int = (v / 65536) % 65536
        return [UInt8(low % 256), UInt8(low / 256), UInt8(high % 256), UInt8(high / 256)]
    }

    static func password16() -> [UInt8] {
        var out: [UInt8] = []
        for c in PASSWORD.utf8 {
            out.append(c)
            out.append(0)
        }
        return out
    }

    /** The bytes with the stream of RC4 for a key laid over them. The key is not empty. */
    static func rc4(_ key: [UInt8], _ bytes: [UInt8]) -> [UInt8] {
        var state: [Int] = []
        var i: Int = 0
        while i < 256 {
            state.append(i)
            i += 1
        }
        var j: Int = 0
        i = 0
        while i < 256 {
            j = (j + state[i] + Int(key[i % key.count])) % 256
            let t: Int = state[i]
            state[i] = state[j]
            state[j] = t
            i += 1
        }
        var out: [UInt8] = []
        out.reserveCapacity(bytes.count)
        i = 0
        j = 0
        for b in bytes {
            i = (i + 1) % 256
            j = (j + state[i]) % 256
            let t: Int = state[i]
            state[i] = state[j]
            state[j] = t
            let k: Int = state[(state[i] + state[j]) % 256]
            out.append(UInt8(Int(b) ^ k))
        }
        return out
    }
}

/** How the records of a workbook are encrypted, from its FILEPASS record. */
private final class BiffCipher {
    /** Whether the oldest method (XOR) is used, not RC4. */
    let xor: Bool
    /** The part of the RC4 key that is the same for the whole workbook. */
    private let base: [UInt8]
    private let sha: Bool
    private let keyBytes: Int

    init(_ xor: Bool, _ base: [UInt8], _ sha: Bool, _ keyBytes: Int) {
        self.xor = xor
        self.base = base
        self.sha = sha
        self.keyBytes = keyBytes
    }

    /** The key changes every 1024 bytes of the stream. */
    func blockKey(_ block: Int) -> [UInt8] {
        let text: [UInt8] = self.base + BiffCrypto.bytes32(block)
        if !self.sha {
            return BiffCrypto.md5(text)
        }
        var key: [UInt8] = [UInt8](jSha1(text)[0..<self.keyBytes])
        if self.keyBytes == 5 {
            while key.count < 16 {
                key.append(0)
            }
        }
        return key
    }

    /** All bytes of the stream decrypted, those that were never encrypted too. */
    func decrypt(_ bytes: [UInt8]) -> [UInt8] {
        if self.xor {
            return []
        }
        var out: [UInt8] = []
        out.reserveCapacity(bytes.count)
        var at: Int = 0
        while at < bytes.count {
            let stop: Int = Swift.min(at + 1024, bytes.count)
            let part: [UInt8] = [UInt8](bytes[at..<stop])
            out.append(contentsOf: BiffCrypto.rc4(self.blockKey(at / 1024), part))
            at = stop
        }
        return out
    }

    /** Whether the known password opens the workbook. */
    func opens(_ verifier: [UInt8], _ hash: [UInt8]) -> Bool {
        let clear: [UInt8] = BiffCrypto.rc4(self.blockKey(0), verifier + hash)
        let first: [UInt8] = [UInt8](clear[0..<verifier.count])
        let second: [UInt8] = [UInt8](clear[verifier.count..<clear.count])
        let expected: [UInt8] = self.sha ? jSha1(first) : BiffCrypto.md5(first)
        return expected == second
    }
}

// ---------------------------------------------------------------------------------- records

/** The kinds of records that are read here, by their numbers. */
private enum Sid {
    static let FORMULA: Int = 0x0006
    static let EOF: Int = 0x000A
    static let FILEPASS: Int = 0x002F
    static let CONTINUE: Int = 0x003C
    static let DCONREF: Int = 0x0051
    static let BOUNDSHEET: Int = 0x0085
    static let WRITEPROTECT: Int = 0x0086
    static let MULRK: Int = 0x00BD
    static let MULBLANK: Int = 0x00BE
    static let DBCELL: Int = 0x00D7
    static let INTERFACEHDR: Int = 0x00E1
    static let MERGECELLS: Int = 0x00E5
    static let SST: Int = 0x00FC
    static let USERSVIEWBEGIN: Int = 0x01AA
    static let USERSVIEWEND: Int = 0x01AB
    static let HYPERLINK: Int = 0x01B8
    static let BLANK: Int = 0x0201
    static let NUMBER: Int = 0x0203
    static let LABEL: Int = 0x0204
    static let BOOLERR: Int = 0x0205
    static let STRING: Int = 0x0207
    static let ROW: Int = 0x0208
    static let ARRAY: Int = 0x0221
    static let TABLE: Int = 0x0236
    static let WINDOW2: Int = 0x023E
    static let LABELSST: Int = 0x00FD
    static let RK: Int = 0x027E
    static let SHRFMLA: Int = 0x04BC
    static let BOF: Int = 0x0809

    /** The records that make up the rows of a sheet; the first of them starts the rows. */
    static let ROWS: JSet<Int> = JSet<Int>([
        ROW, BLANK, BOOLERR, FORMULA, LABEL, LABELSST, NUMBER, RK, ARRAY, SHRFMLA, TABLE
    ])

    /** The records that end the rows: windows, drawings, columns, validation and what belongs to the page. */
    static let AFTER_ROWS: JSet<Int> = JSet<Int>([
        0xB0, 0xEC, 0xED, 0x5D, 0x1B6, 0x7D, 0x80, 0x3D, 0x23E, 0x1B2,
        0x1A, 0x1B, 0x14, 0x15, 0x83, 0x84, 0x26, 0x27, 0x28, 0x29, 0x4D, 0xA1, 0xE9, 0x33, 0x89C
    ])

    /** The records whose content is read here, as the library does; after them a CONTINUE has no place. */
    static let READ: JSet<Int> = JSet<Int>([
        FORMULA, FILEPASS, BOUNDSHEET, WRITEPROTECT, MULBLANK, SST, BLANK, NUMBER, LABEL, BOOLERR, STRING, ROW, LABELSST
    ])

    /** The names that the library has for the records that it knows; the messages show them. */
    static let NAMES: JMap<Int, String> = makeNames()

    private static func makeNames() -> JMap<Int, String> {
        let list: [(Int, String)] = [
        (0x0006, "FormulaRecord"),
        (0x000A, "EOFRecord"),
        (0x000C, "CalcCountRecord"),
        (0x000D, "CalcModeRecord"),
        (0x000E, "PrecisionRecord"),
        (0x000F, "RefModeRecord"),
        (0x0010, "DeltaRecord"),
        (0x0011, "IterationRecord"),
        (0x0012, "ProtectRecord"),
        (0x0013, "PasswordRecord"),
        (0x0014, "HeaderRecord"),
        (0x0015, "FooterRecord"),
        (0x0017, "ExternSheetRecord"),
        (0x0018, "NameRecord"),
        (0x0019, "WindowProtectRecord"),
        (0x001A, "VerticalPageBreakRecord"),
        (0x001B, "HorizontalPageBreakRecord"),
        (0x001C, "NoteRecord"),
        (0x001D, "SelectionRecord"),
        (0x0022, "DateWindow1904Record"),
        (0x0023, "ExternalNameRecord"),
        (0x0026, "LeftMarginRecord"),
        (0x0027, "RightMarginRecord"),
        (0x0028, "TopMarginRecord"),
        (0x0029, "BottomMarginRecord"),
        (0x002A, "PrintHeadersRecord"),
        (0x002B, "PrintGridlinesRecord"),
        (0x002F, "FilePassRecord"),
        (0x0031, "FontRecord"),
        (0x003C, "ContinueRecord"),
        (0x003D, "WindowOneRecord"),
        (0x0040, "BackupRecord"),
        (0x0041, "PaneRecord"),
        (0x0042, "CodepageRecord"),
        (0x0051, "DConRefRecord"),
        (0x0055, "DefaultColWidthRecord"),
        (0x0059, "CRNCountRecord"),
        (0x005A, "CRNRecord"),
        (0x005C, "WriteAccessRecord"),
        (0x005B, "FileSharingRecord"),
        (0x005D, "ObjRecord"),
        (0x005E, "UncalcedRecord"),
        (0x005F, "SaveRecalcRecord"),
        (0x0063, "ObjectProtectRecord"),
        (0x007D, "ColumnInfoRecord"),
        (0x0080, "GutsRecord"),
        (0x0081, "WSBoolRecord"),
        (0x0082, "GridsetRecord"),
        (0x0083, "HCenterRecord"),
        (0x0084, "VCenterRecord"),
        (0x0085, "BoundSheetRecord"),
        (0x0086, "WriteProtectRecord"),
        (0x008C, "CountryRecord"),
        (0x008D, "HideObjRecord"),
        (0x0092, "PaletteRecord"),
        (0x009c, "FnGroupCountRecord"),
        (0x009D, "AutoFilterInfoRecord"),
        (0x00A1, "PrintSetupRecord"),
        (0x00B0, "ViewDefinitionRecord"),
        (0x00B1, "ViewFieldsRecord"),
        (0x00B6, "PageItemRecord"),
        (0x00BE, "MulBlankRecord"),
        (0x00BD, "MulRKRecord"),
        (0x00C1, "MMSRecord"),
        (0x00C5, "DataItemRecord"),
        (0x00D5, "StreamIDRecord"),
        (0x00D7, "DBCellRecord"),
        (0x00DA, "BookBoolRecord"),
        (0x00DD, "ScenarioProtectRecord"),
        (0x00E0, "ExtendedFormatRecord"),
        (0x00E1, "InterfaceHdrRecord"),
        (0x00E2, "InterfaceEndRecord"),
        (0x00E3, "ViewSourceRecord"),
        (0x00E5, "MergeCellsRecord"),
        (0x00EB, "DrawingGroupRecord"),
        (0x00EC, "DrawingRecord"),
        (0x00ED, "DrawingSelectionRecord"),
        (0x00FC, "SSTRecord"),
        (0x00FD, "LabelSSTRecord"),
        (0x00FF, "ExtSSTRecord"),
        (0x0100, "ExtendedPivotTableViewFieldsRecord"),
        (0x013D, "TabIdRecord"),
        (0x0160, "UseSelFSRecord"),
        (0x0161, "DSFRecord"),
        (0x01AA, "UserSViewBegin"),
        (0x01AB, "UserSViewEnd"),
        (0x01AE, "SupBookRecord"),
        (0x01AF, "ProtectionRev4Record"),
        (0x01B0, "CFHeaderRecord"),
        (0x01B1, "CFRuleRecord"),
        (0x01B2, "DVALRecord"),
        (0x01B6, "TextObjectRecord"),
        (0x01B7, "RefreshAllRecord"),
        (0x01B8, "HyperlinkRecord"),
        (0x01BC, "PasswordRev4Record"),
        (0x01BE, "DVRecord"),
        (0x01C1, "RecalcIdRecord"),
        (0x0200, "DimensionsRecord"),
        (0x0201, "BlankRecord"),
        (0x0203, "NumberRecord"),
        (0x0204, "LabelRecord"),
        (0x0205, "BoolErrRecord"),
        (0x0207, "StringRecord"),
        (0x0208, "RowRecord"),
        (0x020B, "IndexRecord"),
        (0x0221, "ArrayRecord"),
        (0x0225, "DefaultRowHeightRecord"),
        (0x0236, "TableRecord"),
        (0x023E, "WindowTwoRecord"),
        (0x027E, "RKRecord"),
        (0x0293, "StyleRecord"),
        (0x041E, "FormatRecord"),
        (0x04BC, "SharedFormulaRecord"),
        (0x0809, "BOFRecord"),
        (0x0850, "ChartFRTInfoRecord"),
        (0x0852, "ChartStartBlockRecord"),
        (0x0853, "ChartEndBlockRecord"),
        (0x0854, "ChartStartObjectRecord"),
        (0x0855, "ChartEndObjectRecord"),
        (0x0856, "CatLabRecord"),
        (0x0867, "FeatHdrRecord"),
        (0x0868, "FeatRecord"),
        (0x0879, "CFHeader12Record"),
        (0x087A, "CFRule12Record"),
        (0x088E, "TableStylesRecord"),
        (0x0894, "NameCommentRecord"),
        (0x089C, "HeaderFooterRecord"),
        (0x1002, "ChartRecord"),
        (0x1003, "SeriesRecord"),
        (0x1006, "DataFormatRecord"),
        (0x100D, "SeriesTextRecord"),
        (0x1015, "LegendRecord"),
        (0x101A, "AreaRecord"),
        (0x101F, "ValueRangeRecord"),
        (0x1033, "BeginRecord"),
        (0x1034, "EndRecord"),
        (0x1045, "SeriesChartGroupIndexRecord"),
        (0x1050, "ChartTitleFormatRecord"),
        (0x1051, "LinkedDataRecord")
        ]
        let out = JMap<Int, String>()
        for pair in list {
            out.put(pair.0, pair.1)
        }
        return out
    }

    static func name(_ sid: Int) -> String {
        return NAMES.get(sid) ?? "UnknownRecord"
    }
}

/** A record, as far as the cells of a sheet need it. */
private final class BiffRecord {
    let sid: Int
    var row: Int = 0
    var column: Int = 0
    /** The type of a BOF, the last column of a ROW, the options of a BOUNDSHEET, the count of blank cells. */
    var number: Int = 0
    /** How many formats a MULBLANK record has. */
    var formats: Int = 0
    var cell: BiffCell = BiffCell(BiffCell.EMPTY, 0, "")
    /** A formula with a text, which stands in the next record. */
    var wantsText: Bool = false
    /** A formula that is shared with other cells: the row and the column of the first of them. */
    var shared: Bool = false
    var sharedRow: Int = 0
    var sharedColumn: Int = 0

    init(_ sid: Int) {
        self.sid = sid
    }
}

/** What a cell holds: a number, a text, a truth value (1 or 0), or nothing that is shown. */
final class BiffCell {
    static let EMPTY: Int = 0
    static let NUMBER: Int = 1
    static let TEXT: Int = 2
    static let TRUTH: Int = 3
    /** A text of the common table; its place there is the number. */
    static let SHARED_TEXT: Int = 4

    let kind: Int
    let number: Double
    let text: String

    init(_ kind: Int, _ number: Double, _ text: String) {
        self.kind = kind
        self.number = number
        self.text = text
    }
}

/** A row of a sheet: its number from 0 and its cells by column. */
final class BiffRow {
    let number: Int
    let cells: JMap<Int, BiffCell> = JMap<Int, BiffCell>()
    /** The length that the row has in the library, which one message shows. */
    var length: Int = 0
    var last: Int = -1

    init(_ number: Int) {
        self.number = number
    }
}

/** The name of a sheet as the workbook lists it. */
final class BiffSheetName {
    let name: String
    let visible: Bool

    init(_ name: String, _ visible: Bool) {
        self.name = name
        self.visible = visible
    }
}

// PORT: beyond the end of an encrypted workbook the library goes on with bytes that it has read before;
// here the end is the end
/** Reads the stream of a workbook record by record, with the decryption and the pieces of long records. */
private final class BiffInput {
    private static let NOT_READ: Int = -1

    private let stream: BiffStream
    private let cipher: BiffCipher?
    private let clear: [UInt8]
    private var at: Int
    // the record that is read: its number, its length (not known yet: -1), how much of it was read
    private(set) var sid: Int = 0
    private var length: Int = -1
    private var offset: Int = 0
    private(set) var nextSid: Int = -1
    private var plain: Bool = false

    init(_ stream: BiffStream, _ at: Int, _ cipher: BiffCipher?) throws {
        self.stream = stream
        self.at = at
        self.cipher = cipher
        if let c = cipher {
            self.clear = c.decrypt(stream.bytes)
        } else {
            self.clear = []
        }
        self.nextSid = try self.readNextSid()
    }

    func place() -> Int {
        return self.at
    }

    // ------------------------------------------------------------------ bytes
    /** Moves on by `n` bytes and gives the place where they start; they are all there. */
    private func take(_ n: Int) throws -> Int {
        let left: Int = self.stream.size - self.at
        if n > left {
            throw IllegalStateException("Buffer underrun - requested " + String(n) + " bytes but " + String(left) + " was available")
        }
        if n > self.stream.bytes.count - self.at {
            if let e = self.stream.failure {
                throw e
            }
            throw NoSuchElementException("Can't read past the end of the stream")
        }
        let from: Int = self.at
        self.at += n
        return from
    }

    /** A byte at a place that `take` gave. */
    private func byte(_ i: Int, _ asIs: Bool) -> Int {
        let raw: Int = Int(self.stream.bytes[i])
        guard let c = self.cipher else {
            return raw
        }
        if asIs || self.plain {
            return raw
        }
        if !c.xor {
            return Int(self.clear[i])
        }
        let turned: Int = (raw * 8) % 256 + raw / 32
        let key: Int = Int(BiffCrypto.XOR_ARRAY[(self.length + i) % 16])
        return turned ^ key
    }

    private func headerNumber() throws -> Int {
        let from: Int = try self.take(2)
        return self.byte(from, true) + self.byte(from + 1, true) * 256
    }

    private func readNextSid() throws -> Int {
        if self.stream.size - self.at < 4 {
            return -1
        }
        let result: Int = try self.headerNumber()
        self.plain = result == Sid.BOF || result == Sid.INTERFACEHDR || result == Sid.FILEPASS
        self.length = BiffInput.NOT_READ
        return result
    }

    // ------------------------------------------------------------------ records
    func hasNextRecord() throws -> Bool {
        if self.length != BiffInput.NOT_READ && self.length != self.offset {
            var why: String = "Initialisation of record 0x" + jHex(self.sid).uppercased()
            why += "(" + Sid.name(self.sid) + ") left " + String(self.remaining())
            why += " bytes remaining still to be read."
            throw IllegalStateException(why)
        }
        if self.length != BiffInput.NOT_READ {
            self.nextSid = try self.readNextSid()
        }
        return self.nextSid != -1
    }

    func nextRecord() throws {
        if self.nextSid == -1 {
            throw IllegalStateException("EOF - next record not available")
        }
        if self.length != BiffInput.NOT_READ {
            throw IllegalStateException("Cannot call nextRecord() without checking hasNextRecord() first")
        }
        self.sid = self.nextSid
        self.offset = 0
        self.length = try self.headerNumber()
        if self.length > 8224 {
            throw IllegalStateException("The content of an excel record cannot exceed 8224 bytes")
        }
    }

    func remaining() -> Int {
        if self.length == BiffInput.NOT_READ {
            return 0
        }
        return self.length - self.offset
    }

    private func isContinueNext() throws -> Bool {
        if self.length != BiffInput.NOT_READ && self.offset != self.length {
            throw IllegalStateException("Should never be called before end of current record")
        }
        if !(try self.hasNextRecord()) {
            return false
        }
        return self.nextSid == Sid.CONTINUE
    }

    /** Whether the record has ended and no CONTINUE record follows. */
    func isDone() throws -> Bool {
        if self.remaining() != 0 {
            return false
        }
        return !(try self.hasNextRecord()) || self.nextSid != Sid.CONTINUE
    }

    /** Skips what is left of the record. */
    func skipRest() throws {
        let n: Int = self.remaining()
        if n > 0 {
            _ = try self.take(n)
            self.offset += n
        }
    }

    // ------------------------------------------------------------------ fields
    /** Makes sure that a field of `n` bytes can be read, if need be from the CONTINUE record that follows. */
    private func field(_ n: Int) throws -> Int {
        let left: Int = self.remaining()
        if left < n {
            var moved: Bool = false
            if left == 0 {
                moved = try self.isContinueNext()
            }
            if !moved {
                throw IllegalStateException("Not enough data (" + String(left) + ") to read requested (" + String(n) + ") bytes")
            }
            try self.nextRecord()
        }
        self.offset += n
        return try self.take(n)
    }

    func readUByte() throws -> Int {
        let from: Int = try self.field(1)
        return self.byte(from, false)
    }

    func readUShort() throws -> Int {
        let from: Int = try self.field(2)
        return self.byte(from, false) + self.byte(from + 1, false) * 256
    }

    func readShort() throws -> Int {
        let v: Int = try self.readUShort()
        return v > 32767 ? v - 65536 : v
    }

    func readInt() throws -> Int {
        let from: Int = try self.field(4)
        let low: Int = self.byte(from, false) + self.byte(from + 1, false) * 256
        let high: Int = self.byte(from + 2, false) + self.byte(from + 3, false) * 256
        let v: Int = low + high * 65536
        return v > 2147483647 ? v - 4294967296 : v
    }

    /** The eight bytes of a float. */
    func readEight() throws -> [UInt8] {
        let from: Int = try self.field(8)
        var out: [UInt8] = []
        var i: Int = 0
        while i < 8 {
            out.append(UInt8(self.byte(from + i, false)))
            i += 1
        }
        return out
    }

    /** Bytes that may run on in the next records; `asIs` for those that are never encrypted. */
    func readBytes(_ count: Int, _ asIs: Bool) throws -> [UInt8] {
        var out: [UInt8] = []
        var left: Int = count
        while left > 0 {
            var chunk: Int = Swift.min(self.remaining(), left)
            if chunk == 0 {
                if !(try self.hasNextRecord()) {
                    var why: String = "Can't read the remaining " + String(left)
                    why += " bytes of the requested " + String(count)
                    why += " bytes. No further record exists."
                    throw IllegalStateException(why)
                }
                try self.nextRecord()
                chunk = Swift.min(self.remaining(), left)
            }
            if chunk <= 0 {
                var why: String = "Need to have a valid next chunk, but had: " + String(chunk)
                why += " with len: " + String(left)
                why += " and available: " + String(self.remaining())
                throw IllegalStateException(why)
            }
            let from: Int = try self.take(chunk)
            var i: Int = 0
            while i < chunk {
                out.append(UInt8(self.byte(from + i, asIs)))
                i += 1
            }
            self.offset += chunk
            left -= chunk
        }
        return out
    }

    /**
     * A text of so many characters, of one byte or two bytes each. When it runs on in a CONTINUE
     * record, that begins with a byte that says which of the two holds from there.
     */
    func readText(_ count: Int, _ oneByte: Bool) throws -> String {
        var units: [UInt16] = []
        var narrow: Bool = oneByte
        while true {
            let here: Int = narrow ? self.remaining() : self.remaining() / 2
            let wanted: Int = count - units.count
            var n: Int = Swift.min(wanted, here)
            while n > 0 {
                let c: Int = try (narrow ? self.readUByte() : self.readUShort())
                units.append(UInt16(c))
                n -= 1
            }
            if wanted <= here {
                return String(decoding: units, as: UTF16.self)
            }
            if !(try self.isContinueNext()) {
                throw IllegalStateException("Expected to find a ContinueRecord in order to read remaining "
                    + String(count - units.count) + " of " + String(count) + " chars")
            }
            try self.nextRecord()
            let flag: Int = try self.readUByte()
            if flag != 0 && flag != 1 {
                throw IllegalStateException("Invalid compressFlag: " + String(flag > 127 ? flag - 256 : flag))
            }
            narrow = flag == 0
        }
    }
}

// ---------------------------------------------------------------------------------- workbook

/** The sheets of a workbook with their cells. */
final class BiffWorkbook {
    /** The names of the sheets, as the workbook lists them. */
    let names: JList<BiffSheetName> = JList<BiffSheetName>()
    /** The sheets in the order in which they stand in the file; the rows of each in ascending order. */
    let sheets: JList<JList<BiffRow>> = JList<JList<BiffRow>>()

    private let texts: JList<String> = JList<String>()
    private let records: JList<BiffRecord> = JList<BiffRecord>()
    private var next: Int = 0
    // while the records are read
    private var lastSid: Int = -1
    private var depth: Int = 0
    private var closed: Bool = false

    /** Opens the workbook in a compound file; every failure is a `JException`. */
    init(_ file: CompoundFile) throws {
        let entry: BiffEntry = try BiffWorkbook.find(try file.root())
        try self.readRecords(try file.read(entry))
        self.next = self.records.size()
        var i: Int = 0
        while i < self.records.size() {
            if self.records.get(i).sid == Sid.EOF {
                self.next = i + 1
                break
            }
            i += 1
        }
        while self.next < self.records.size() {
            if let rows: JList<BiffRow> = try self.readSheet() {
                self.sheets.add(rows)
            }
        }
    }

    private static func find(_ root: BiffEntry) throws -> BiffEntry {
        var workbook: BiffEntry? = nil
        var book: BiffEntry? = nil
        var encrypted: Bool = false
        var old: Bool = false
        for e in root.children {
            // of several names that differ only in upper and lower case the last one counts
            let upper: String = e.name.uppercased()
            if upper == "WORKBOOK" {
                workbook = e
            } else if upper == "BOOK" {
                book = e
            } else if upper == "ENCRYPTEDPACKAGE" {
                encrypted = true
            }
            if e.name == "Book" {
                old = true
            }
        }
        if let found: BiffEntry = workbook {
            return found
        }
        if encrypted {
            throw IllegalArgumentException("The supplied spreadsheet seems to be an Encrypted .xlsx file. "
                + "It must be decrypted before use by XSSF, it cannot be used by HSSF")
        }
        if old {
            throw IllegalArgumentException("The supplied spreadsheet seems to be Excel 5.0/7.0 (BIFF5) format. "
                + "POI only supports BIFF8 format (from Excel versions 97/2000/XP/2003)")
        }
        if let found: BiffEntry = book {
            return found
        }
        throw IllegalArgumentException("The supplied POIFSFileSystem does not contain a BIFF8 'Workbook' entry.")
    }

    // ------------------------------------------------------------------ reading the records
    private func readRecords(_ stream: BiffStream) throws {
        var input: BiffInput = try BiffInput(stream, 0, nil)
        try input.nextRecord()
        var sid: Int = try self.readOne(input)
        if sid == Sid.BOF {
            self.depth = 1
            if try input.hasNextRecord() {
                try input.nextRecord()
                sid = try self.readFirst(input)
                if sid == Sid.WRITEPROTECT {
                    if try input.hasNextRecord() {
                        try input.nextRecord()
                        sid = try self.readFirst(input)
                    }
                }
                if sid == Sid.EOF {
                    throw IllegalStateException("Nothing between BOF and EOF")
                }
            }
        }
        self.lastSid = sid
        if let cipher: BiffCipher = self.found {
            input = try BiffInput(stream, input.place(), cipher)
        }
        while try input.hasNextRecord() {
            // the last sheet is followed by nothing that belongs to the workbook
            if self.closed && input.nextSid != Sid.BOF {
                break
            }
            try input.nextRecord()
            try self.readNext(input)
            if self.records.size() > 5000000 {
                throw IllegalStateException(CompoundFile.tooLarge(self.records.size(), 5000000))
            }
        }
    }

    private var found: BiffCipher?

    private func readFirst(_ input: BiffInput) throws -> Int {
        if input.sid == Sid.FILEPASS {
            self.records.add(BiffRecord(Sid.FILEPASS))
            self.found = try BiffWorkbook.readCipher(input)
            return Sid.FILEPASS
        }
        return try self.readOne(input)
    }

    private func readNext(_ input: BiffInput) throws {
        let sid: Int = input.sid
        self.closed = false
        if sid == Sid.CONTINUE {
            // it belongs to a record that is not known, which the library keeps; after a known one it is
            // either part of that or an error
            try input.skipRest()
            if Sid.READ.contains(self.lastSid) {
                throw IllegalStateException("Unhandled Continue Record followining class org.apache.poi.hssf.record."
                    + Sid.name(self.lastSid))
            }
            return
        }
        _ = try self.readOne(input)
        if sid == Sid.BOF {
            self.depth += 1
        } else if sid == Sid.EOF {
            self.depth -= 1
            if self.depth < 1 {
                self.closed = true
            }
        } else if sid != Sid.DBCELL && sid != Sid.RK && sid != Sid.MULRK {
            self.lastSid = sid
        }
    }

    /** Reads the record at which the input stands and keeps what the cells need. */
    private func readOne(_ input: BiffInput) throws -> Int {
        let sid: Int = input.sid
        if sid == Sid.MULRK {
            try self.readNumbers(input)
            return sid
        }
        if sid == Sid.BOUNDSHEET {
            _ = try input.readBytes(4, true)
            let options: Int = try input.readUShort()
            let length: Int = try input.readUByte()
            let wide: Int = try input.readUByte()
            let name: String = try input.readText(length, wide % 2 == 0)
            self.names.add(BiffSheetName(name, options % 4 == 0))
            return sid
        }
        if sid == Sid.SST {
            try self.readTexts(input)
            return sid
        }
        let r = BiffRecord(sid == Sid.RK ? Sid.NUMBER : sid)
        if sid == Sid.BOF {
            _ = try input.readShort()
            r.number = try input.readShort()
            for n in [2, 2, 4, 4] {
                if input.remaining() >= n {
                    _ = try input.readShort()
                    if n == 4 {
                        _ = try input.readShort()
                    }
                }
            }
        } else if sid == Sid.WRITEPROTECT {
            if input.remaining() == 2 {
                _ = try input.readShort()
            }
        } else if sid == Sid.EOF {
            // it has no content; if it has, the next record is not read
        } else if sid == Sid.ROW {
            r.row = try input.readUShort()
            _ = try input.readShort()
            r.number = try input.readShort()
            var i: Int = 0
            while i < 5 {
                _ = try input.readShort()
                i += 1
            }
        } else if sid == Sid.MULBLANK {
            r.row = try input.readUShort()
            r.column = try input.readShort()
            r.formats = (input.remaining() - 2) / 2
            if r.formats < 0 {
                throw IllegalStateException(String(r.formats))
            }
            var i: Int = 0
            while i < r.formats {
                _ = try input.readShort()
                i += 1
            }
            r.number = try input.readShort() - r.column + 1
        } else if sid == Sid.STRING {
            let length: Int = try input.readUShort()
            let wide: Int = try input.readUByte()
            r.cell = BiffCell(BiffCell.TEXT, 0, try input.readText(length, wide == 0))
        } else if BiffWorkbook.isCell(sid) {
            r.row = try input.readUShort()
            r.column = try input.readShort()
            _ = try input.readShort()
            try self.readCell(sid, input, r)
        } else {
            // PORT: the library also takes apart the records that do not matter here (styles, names,
            // drawings, page settings and others) and refuses the file when one of them is damaged;
            // here they are passed over
            try input.skipRest()
        }
        if sid != Sid.DBCELL {
            self.records.add(r)
        }
        return sid
    }

    private static func isCell(_ sid: Int) -> Bool {
        if sid == Sid.BLANK || sid == Sid.NUMBER || sid == Sid.LABEL || sid == Sid.BOOLERR {
            return true
        }
        return sid == Sid.LABELSST || sid == Sid.RK || sid == Sid.FORMULA
    }

    private func readCell(_ sid: Int, _ input: BiffInput, _ r: BiffRecord) throws {
        if sid == Sid.NUMBER {
            r.cell = BiffCell(BiffCell.NUMBER, BiffWorkbook.double(try input.readEight()), "")
        } else if sid == Sid.RK {
            r.cell = BiffCell(BiffCell.NUMBER, BiffWorkbook.shortNumber(try input.readInt()), "")
        } else if sid == Sid.LABELSST {
            r.cell = BiffCell(BiffCell.SHARED_TEXT, Double(try input.readInt()), "")
        } else if sid == Sid.LABEL {
            let length: Int = try input.readShort()
            let wide: Int = try input.readUByte()
            var text: String = ""
            if length > 0 {
                text = try input.readText(length, wide % 2 == 0)
            }
            r.cell = BiffCell(BiffCell.TEXT, 0, text)
            try input.skipRest()
        } else if sid == Sid.BOOLERR {
            let size: Int = input.remaining()
            var value: Int = 0
            if size == 2 {
                value = try input.readUByte()
            } else if size == 3 {
                value = try input.readUShort()
            } else {
                throw IllegalStateException("Unexpected size (" + String(size) + ") for BOOLERR record.")
            }
            let flag: Int = try input.readUByte()
            if flag == 0 {
                r.cell = BiffCell(BiffCell.TRUTH, value != 0 ? 1 : 0, "")
            } else if flag != 1 {
                throw IllegalStateException("Unexpected isError flag (" + String(flag) + ") for BOOLERR record.")
            }
        } else if sid == Sid.FORMULA {
            try self.readFormula(input, r)
        }
    }

    /** A formula: only the value that was last calculated for it counts. */
    private func readFormula(_ input: BiffInput, _ r: BiffRecord) throws {
        let value: [UInt8] = try input.readEight()
        let options: Int = try input.readUShort()
        if value[6] == 255 && value[7] == 255 {
            let kind: Int = Int(value[0])
            if kind == 0 {
                r.wantsText = true
            } else if kind == 1 {
                r.cell = BiffCell(BiffCell.TRUTH, value[2] != 0 ? 1 : 0, "")
            } else if kind > 3 {
                throw IllegalStateException("Bad special value code (" + String(kind > 127 ? kind - 256 : kind) + ")")
            }
        } else {
            r.cell = BiffCell(BiffCell.NUMBER, BiffWorkbook.double(value), "")
        }
        _ = try input.readInt()
        _ = try input.readShort()
        // PORT: of the formula itself only the reference to a shared formula is looked at
        let sharedBit: Bool = (options / 8) % 2 == 1
        if sharedBit && input.remaining() == 5 {
            let token: Int = try input.readUByte()
            r.sharedRow = try input.readUShort()
            r.sharedColumn = try input.readUShort()
            r.shared = token == 1 || token == 2
        }
        try input.skipRest()
    }

    /** A record with the numbers of several cells side by side. */
    private func readNumbers(_ input: BiffInput) throws {
        let row: Int = try input.readUShort()
        let first: Int = try input.readShort()
        let count: Int = (input.remaining() - 2) / 6
        var values: [Double] = []
        while values.count < count {
            _ = try input.readShort()
            values.append(BiffWorkbook.shortNumber(try input.readInt()))
        }
        let columns: Int = try input.readShort() - first + 1
        if columns < 0 {
            throw IllegalStateException("Cannot create RKRecords with negative number of columns: " + String(columns))
        }
        if columns == 0 {
            throw IndexOutOfBoundsException("Index 0 out of bounds for length 0")
        }
        if columns > values.count {
            throw IndexOutOfBoundsException("Index " + String(values.count) + " out of bounds for length " + String(values.count))
        }
        var i: Int = 0
        while i < columns {
            let r = BiffRecord(Sid.NUMBER)
            r.row = row
            r.column = BiffWorkbook.int16(first + i)
            r.cell = BiffCell(BiffCell.NUMBER, values[i], "")
            self.records.add(r)
            i += 1
        }
    }

    private static func int16(_ v: Int) -> Int {
        return v > 32767 ? v - 65536 : v
    }

    /** A float from its eight bytes, lowest first. */
    private static func double(_ b: [UInt8]) -> Double {
        var bits: UInt64 = 0
        for x in b.reversed() {
            bits = (bits << 8) | UInt64(x)
        }
        return Double(bitPattern: bits)
    }

    /** A number in four bytes: a whole number or the upper part of a float, either of them perhaps times 100. */
    private static func shortNumber(_ n: Int) -> Double {
        // the lowest two bits are flags
        let unsigned: Int = n < 0 ? n + 4294967296 : n
        let flags: Int = unsigned % 4
        var value: Double = 0
        if flags >= 2 {
            value = Double((n - flags) / 4)
        } else {
            var bytes: [UInt8] = [0, 0, 0, 0]
            bytes.append(contentsOf: BiffCrypto.bytes32(unsigned - flags))
            value = double(bytes)
        }
        if flags % 2 == 1 {
            value = value / 100
        }
        return value
    }

    // ------------------------------------------------------------------ the common table of texts
    private func readTexts(_ input: BiffInput) throws {
        self.texts.clear()
        let total: Int = try input.readInt()
        let count: Int = try input.readInt()
        if total == 0 {
            return
        }
        var i: Int = 0
        while i < count {
            // fewer texts than stated are no error as long as no cell asks for one of the others
            if try input.isDone() {
                return
            }
            self.texts.add(try self.readSharedText(input))
            i += 1
        }
    }

    /** A text of the table, without its formats and its phonetic hints. */
    private func readSharedText(_ input: BiffInput) throws -> String {
        let count: Int = try input.readUShort()
        let flags: Int = try input.readUByte()
        let wide: Bool = flags % 2 == 1
        let extended: Bool = (flags / 4) % 2 == 1
        let rich: Bool = (flags / 8) % 2 == 1
        var runs: Int = 0
        var more: Int = 0
        if rich {
            runs = try input.readShort()
        }
        if extended {
            more = try input.readInt()
        }
        let text: String = try input.readText(count, !wide)
        while runs > 0 {
            _ = try input.readShort()
            _ = try input.readShort()
            runs -= 1
        }
        if more > 0 {
            try self.skipPhonetic(input, more)
        }
        return text
    }

    private func skipPhonetic(_ input: BiffInput, _ stated: Int) throws {
        let mark: Int = try input.readShort()
        if mark == -1 {
            return
        }
        if mark != 1 {
            var rest: Int = stated - 2
            while rest > 0 {
                _ = try input.readUByte()
                rest -= 1
            }
            return
        }
        let size: Int = try input.readShort()
        _ = try input.readShort()
        _ = try input.readShort()
        try self.skipPairs(input, 1)
        let length: Int = try input.readShort()
        var again: Int = try input.readShort()
        if length == 0 && again > 0 {
            again = 0
        }
        if length != again {
            throw IllegalStateException("The two length fields of the Phonetic Text don't agree! " + String(length) + " vs "
                + String(again))
        }
        if length < 0 {
            throw IllegalStateException("Can't allocate an array of length < 0, but had " + String(length * 2) + " and 100000000")
        }
        _ = try input.readBytes(length * 2, false)
        let data: Int = size - 4 - 6 - 2 * length
        let runs: Int = data / 6
        if runs < 0 {
            throw IllegalStateException(String(runs))
        }
        try self.skipPairs(input, runs * 3)
        var rest: Int = data - runs * 6
        while rest > 0 {
            _ = try input.readUByte()
            rest -= 1
        }
    }

    /** Numbers of two bytes that may be parted by the end of a record. */
    private func skipPairs(_ input: BiffInput, _ count: Int) throws {
        var i: Int = 0
        while i < count {
            _ = try input.readUByte()
            _ = try input.readUByte()
            i += 1
        }
    }

    // ------------------------------------------------------------------ encryption
    private static func readCipher(_ input: BiffInput) throws -> BiffCipher {
        let type: Int = try input.readUShort()
        if type != 0 && type != 1 {
            throw IllegalStateException("invalid encryption type")
        }
        var major: Int = 0
        var minor: Int = 0
        if type == 1 {
            major = try input.readUShort()
            minor = try input.readUShort()
        }
        if major == 0 && minor == 0 {
            let key: [UInt8] = try input.readBytes(2, false)
            let verifier: [UInt8] = try input.readBytes(2, false)
            let keyNumber: Int = Int(key[0]) + Int(key[1]) * 256
            let verifierNumber: Int = Int(verifier[0]) + Int(verifier[1]) * 256
            if keyNumber != BiffCrypto.XOR_KEY || verifierNumber != BiffCrypto.XOR_VERIFIER {
                throw wrongPassword()
            }
            return BiffCipher(true, [], false, 0)
        }
        if major == 1 && minor == 1 {
            let salt: [UInt8] = try input.readBytes(16, false)
            let verifier: [UInt8] = try input.readBytes(16, false)
            let hash: [UInt8] = try input.readBytes(16, false)
            let start: [UInt8] = [UInt8](BiffCrypto.md5(BiffCrypto.password16())[0..<5])
            var text: [UInt8] = []
            var i: Int = 0
            while i < 16 {
                text.append(contentsOf: start)
                text.append(contentsOf: salt)
                i += 1
            }
            let base: [UInt8] = [UInt8](BiffCrypto.md5(text)[0..<5])
            return try checked(BiffCipher(false, base, false, 16), verifier, hash)
        }
        let flags: Int = try input.readInt()
        if minor == 2 && major >= 2 && major <= 4 {
            return try readCryptoApi(input)
        }
        // PORT: for the versions of newer files (4.4) the library fails in another way
        var why: String = "Unknown encryption: version major: " + String(major)
        why += " / version minor: " + String(minor)
        why += " / fCrypto: " + bit(flags, 4)
        why += " / fExternal: " + bit(flags, 16)
        why += " / fDocProps: " + bit(flags, 8)
        why += " / fAES: " + bit(flags, 32)
        throw IllegalStateException(why)
    }

    private static func bit(_ flags: Int, _ which: Int) -> String {
        return (flags & which) != 0 ? "true" : "false"
    }

    private static func wrongPassword() -> JException {
        return IllegalStateException("Default password is invalid for salt/verifier/verifierHash")
    }

    private static func checked(_ cipher: BiffCipher, _ verifier: [UInt8], _ hash: [UInt8]) throws -> BiffCipher {
        if !cipher.opens(verifier, hash) {
            throw wrongPassword()
        }
        return cipher
    }

    /** The method of Windows' CryptoAPI: RC4 with keys of 40 to 128 bits made with SHA-1. */
    private static func readCryptoApi(_ input: BiffInput) throws -> BiffCipher {
        _ = try input.readInt()
        _ = try input.readInt()
        _ = try input.readInt()
        let method: Int = try input.readInt()
        if method != 0x6801 {
            throw IllegalStateException("cipher algorithm " + String(method) + " not found")
        }
        if try input.readInt() != 0x8004 {
            throw IllegalStateException("hash algorithm not found")
        }
        var bits: Int = try input.readInt()
        if bits == 0 {
            bits = 40
        }
        if bits < 40 || bits > 128 || bits % 8 != 0 {
            throw IllegalStateException("invalid keysize " + String(bits) + " for cipher algorithm rc4")
        }
        let provider: Int = try input.readInt()
        if provider != 1 && provider != 0x18 {
            throw IllegalStateException("cipher provider not found")
        }
        _ = try input.readEight()
        // the name of the provider, which some programs leave out: then the size of the salt is next
        let low: Int = try input.readUShort()
        let high: Int = try input.readUShort()
        var saltSize: Int = low + high * 65536
        if saltSize != 16 {
            var c: Int = low == 0 ? 0 : high
            if low == 0 {
                // the name is empty: what was read as its second character belongs to the size
                let upper: Int = try input.readUShort()
                saltSize = high + upper * 65536
            } else {
                while c != 0 {
                    c = try input.readUShort()
                }
                saltSize = try input.readInt()
            }
        }
        if saltSize != 16 {
            let shown: Int = saltSize > 2147483647 ? saltSize - 4294967296 : saltSize
            throw IllegalArgumentException("Salt size != 16: " + String(shown))
        }
        let salt: [UInt8] = try input.readBytes(16, false)
        let verifier: [UInt8] = try input.readBytes(16, false)
        _ = try input.readInt()
        let hash: [UInt8] = try input.readBytes(20, false)
        let base: [UInt8] = jSha1(salt + BiffCrypto.password16())
        return try checked(BiffCipher(false, base, true, bits / 8), verifier, hash)
    }

    // ------------------------------------------------------------------ sheets
    private func peek() -> Int {
        return self.next < self.records.size() ? self.records.get(self.next).sid : -1
    }

    private func take() throws -> BiffRecord {
        if self.next >= self.records.size() {
            throw NoSuchElementException("Attempt to read past end of record stream")
        }
        let r: BiffRecord = self.records.get(self.next)
        self.next += 1
        return r
    }

    /** The next sheet; nil for a part of the file that is no sheet. */
    private func readSheet() throws -> JList<BiffRow>? {
        if self.peek() != Sid.BOF {
            throw IllegalStateException("BOF record expected")
        }
        let start: BiffRecord = try self.take()
        // a worksheet, a chart or a sheet with macros
        if start.number != 0x10 && start.number != 0x20 && start.number != 0x40 {
            while self.next < self.records.size() {
                let r: BiffRecord = try self.take()
                if r.sid == Sid.EOF {
                    break
                }
            }
            return nil
        }
        var rows: JList<BiffRow>? = nil
        var window: Bool = false
        while self.next < self.records.size() {
            let sid: Int = self.peek()
            if Sid.ROWS.contains(sid) {
                if rows != nil {
                    throw IllegalStateException("row/cell records found in the wrong place")
                }
                rows = try self.readRows()
                continue
            }
            if sid == Sid.USERSVIEWBEGIN {
                while self.peek() != Sid.USERSVIEWEND {
                    _ = try self.take()
                }
            } else if sid == Sid.BOF {
                // a chart in the sheet
                while self.peek() != Sid.EOF {
                    _ = try self.take()
                }
                _ = try self.take()
                continue
            }
            _ = try self.take()
            if sid == Sid.EOF {
                break
            }
            if sid == Sid.WINDOW2 {
                window = true
            }
        }
        if !window {
            throw IllegalStateException("WINDOW2 was not found")
        }
        return rows ?? JList<BiffRow>()
    }

    /** The records of rows and cells, which stand together in a sheet. */
    private func readRows() throws -> JList<BiffRow> {
        let kept: JList<BiffRecord> = JList<BiffRecord>()
        // the first cells of the formulas that several cells share
        let shared: JSet<Int> = JSet<Int>()
        var before: BiffRecord? = nil
        while !Sid.AFTER_ROWS.contains(self.peek()) {
            if self.peek() == Sid.EOF {
                throw IllegalArgumentException("Found EOFRecord before WindowTwoRecord was encountered")
            }
            if self.next >= self.records.size() {
                throw IllegalStateException("Failed to find end of row/cell records")
            }
            let r: BiffRecord = try self.take()
            if r.sid == Sid.SHRFMLA {
                guard let formula: BiffRecord = before, formula.sid == Sid.FORMULA else {
                    // PORT: the library also shows the content of that record
                    var name: String = "null"
                    if let b: BiffRecord = before {
                        name = Sid.name(b.sid)
                    }
                    throw IllegalStateException("Shared formula record should follow a FormulaRecord, but had " + name)
                }
                shared.add(BiffWorkbook.place(formula.row, formula.column))
            } else if r.sid != Sid.MERGECELLS && r.sid != Sid.ARRAY && r.sid != Sid.TABLE {
                kept.add(r)
            }
            before = r
        }
        return try self.arrange(kept, shared)
    }

    private static func place(_ row: Int, _ column: Int) -> Int {
        return row * 65536 + (column < 0 ? column + 65536 : column)
    }

    /** Puts the cells in their rows. A later cell replaces an earlier one at the same place. */
    private func arrange(_ kept: JList<BiffRecord>, _ shared: JSet<Int>) throws -> JList<BiffRow> {
        let byNumber: JMap<Int, BiffRow> = JMap<Int, BiffRow>()
        let widths: JMap<Int, Int> = JMap<Int, Int>()
        var i: Int = 0
        while i < kept.size() {
            let r: BiffRecord = kept.get(i)
            i += 1
            let sid: Int = r.sid
            if sid == Sid.ROW {
                widths.put(r.row, r.number)
            } else if sid == Sid.MULBLANK {
                var k: Int = 0
                while k < r.number {
                    if k >= r.formats {
                        throw IndexOutOfBoundsException("Index " + String(k) + " out of bounds for length " + String(r.formats))
                    }
                    try self.put(byNumber, r.row, BiffWorkbook.int16(r.column + k), r.cell)
                    k += 1
                }
            } else if BiffWorkbook.isCell(sid) {
                var cell: BiffCell = r.cell
                if sid == Sid.FORMULA {
                    var text: BiffCell? = nil
                    if i < kept.size() && kept.get(i).sid == Sid.STRING {
                        text = kept.get(i).cell
                        i += 1
                    }
                    if r.wantsText {
                        guard let t: BiffCell = text else {
                            throw IllegalStateException("Formula record flag is set but String record was not found")
                        }
                        cell = t
                    }
                    if r.shared && !shared.contains(BiffWorkbook.place(r.sharedRow, r.sharedColumn)) {
                        throw IllegalArgumentException("Failed to find a matching shared formula record for cell: "
                            + "org.apache.poi.ss.util.CellReference [" + BiffWorkbook.letters(r.sharedColumn)
                            + String(r.sharedRow + 1) + "]")
                    }
                }
                try self.put(byNumber, r.row, r.column, cell)
            } else if sid != Sid.DCONREF && sid != Sid.HYPERLINK && Sid.NAMES.containsKey(sid) {
                throw IllegalArgumentException("Unexpected record type (org.apache.poi.hssf.record." + Sid.name(sid) + ")")
            }
        }
        for number in BiffWorkbook.sorted(widths.keySet()) {
            let width: Int = widths.get(number) ?? 0
            if width < 0 {
                throw IllegalArgumentException("Had invalid column counts: " + String(width) + " and 5")
            }
        }
        let out: JList<BiffRow> = JList<BiffRow>()
        for number in BiffWorkbook.sorted(byNumber.keySet()) {
            if let row: BiffRow = byNumber.get(number) {
                out.add(try self.resolve(row))
            }
        }
        return out
    }

    private static func sorted(_ numbers: [Int]) -> [Int] {
        return numbers.sorted()
    }

    private func put(_ rows: JMap<Int, BiffRow>, _ number: Int, _ column: Int, _ cell: BiffCell) throws {
        let row: BiffRow
        if let known: BiffRow = rows.get(number) {
            row = known
        } else {
            row = BiffRow(number)
            row.length = column + 1 < 10 ? 10 : column + 1
            rows.put(number, row)
        }
        if column >= row.length {
            row.length = row.length * 2 < column + 1 ? column + 1 : row.length * 2
        }
        if column < 0 {
            throw IndexOutOfBoundsException("Index " + String(column) + " out of bounds for length " + String(row.length))
        }
        row.cells.put(column, cell)
        if column > row.last {
            row.last = column
        }
    }

    /** Puts the texts of the common table in the cells of a row. */
    private func resolve(_ row: BiffRow) throws -> BiffRow {
        for column in BiffWorkbook.sorted(row.cells.keySet()) {
            if let cell: BiffCell = row.cells.get(column) {
                if cell.kind == BiffCell.SHARED_TEXT {
                    let text: String = try self.texts.getChecked(Int(cell.number))
                    row.cells.put(column, BiffCell(BiffCell.TEXT, 0, text))
                }
            }
        }
        return row
    }

    /** The letters of a column, from 0. */
    private static func letters(_ column: Int) -> String {
        var out: String = ""
        var n: Int = column + 1
        while n > 0 {
            let digit: Int = (n - 1) % 26
            out = jChar(UInt16(65 + digit)) + out
            n = (n - 1) / 26
        }
        return out
    }
}
