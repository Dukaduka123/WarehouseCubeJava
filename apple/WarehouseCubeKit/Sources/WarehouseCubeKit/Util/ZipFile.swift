import Foundation

// Zip archives: read as the library of the Java program reads them (commons-compress 1.26,
// `ZipFile`), with its choices for archives that are not quite in order, and written in the
// plainest form that Excel opens.

/** An entry of an archive, as the directory of the archive states it. */
public final class ZipEntry {
    public let name: String
    /** The size of the content when it is decompressed, as stated (not checked). */
    public let size: Int
    public let compressedSize: Int
    /** 0 is stored, 8 is deflated. */
    public let method: Int
    public let encrypted: Bool
    /** The check sum of the content, as stated (not checked by `read`, as in Java). */
    public let crc: UInt32
    /** Where the data starts in the archive. */
    let dataOffset: Int

    init(_ name: String, _ size: Int, _ compressedSize: Int, _ method: Int, _ encrypted: Bool, _ crc: UInt32, _ dataOffset: Int) {
        self.name = name
        self.size = size
        self.compressedSize = compressedSize
        self.method = method
        self.encrypted = encrypted
        self.crc = crc
        self.dataOffset = dataOffset
    }

    public func isDirectory() -> Bool {
        return name.hasSuffix("/")
    }
}

/** Reads numbers of an archive, lowest byte first. Every place is checked: an end that comes too early is an `IOException`. */
private struct ZipReader {
    let data: [UInt8]

    init(_ data: [UInt8]) {
        self.data = data
    }

    func u16(_ at: Int) throws -> Int {
        if at < 0 || at > self.data.count - 2 {
            throw IOException("Truncated ZIP file")
        }
        return Int(self.data[at]) + Int(self.data[at + 1]) * 256
    }

    func u32(_ at: Int) throws -> Int {
        let low = try self.u16(at)
        let high = try self.u16(at + 2)
        return low + high * 65536
    }

    /** A number of eight bytes; -1 for one that is negative in Java. */
    func u64(_ at: Int) throws -> Int {
        let low = try self.u32(at)
        let high = try self.u32(at + 4)
        if high >= 2147483648 {
            return -1
        }
        return low + high * 4294967296
    }

    func bytes(_ at: Int, _ n: Int) throws -> [UInt8] {
        if n < 0 || at < 0 || at > self.data.count || n > self.data.count - at {
            throw IOException("Truncated ZIP file")
        }
        return [UInt8](self.data[at..<(at + n)])
    }
}

/** An entry while the directory is read. */
private struct ZipRaw {
    var name: String = ""
    var rawName: [UInt8] = []
    var isUtf8: Bool = false
    /** Made by a program for MS-DOS or Windows: the folders of its name may be parted by a backslash. */
    var fat: Bool = false
    var encrypted: Bool = false
    var method: Int = 0
    var crc: Int = 0
    var size: Int = 0
    var compressedSize: Int = 0
    var offset: Int = 0
    var extra: [UInt8] = []

    init() {
    }
}

public final class ZipFile {
    private let data: [UInt8]
    private var all: [ZipEntry] = []
    private var byName: [String: Int] = [:]

    /** Reads the directory of an archive; an `IOException` when there is none or it is damaged. */
    public init(_ data: [UInt8]) throws {
        self.data = data
        let reader = ZipReader(data)
        let end = try ZipFile.findEnd(reader)
        // what stands before the archive in the file moves every offset
        var shift = 0
        var directory = 0
        if try ZipFile.hasZip64(reader, end) {
            let record = try reader.u64(end - 20 + 8)
            if record < 0 || record > data.count - 4 {
                throw IOException("Truncated ZIP file")
            }
            if try reader.u32(record) != 0x06064B50 {
                throw IOException("Archive's ZIP64 end of central directory locator is corrupt.")
            }
            directory = try reader.u64(record + 48)
        } else {
            let length = try reader.u32(end + 12)
            let start = try reader.u32(end + 16)
            shift = Swift.max(end - length - start, 0)
            directory = start + shift
        }
        if directory < 0 || directory > data.count {
            throw IOException("Truncated ZIP file")
        }

        var raws: [ZipRaw] = []
        var at = directory
        var signature = try reader.u32(at)
        if signature != 0x02014B50 && shift <= data.count - 4 {
            if try reader.u32(shift) == 0x04034B50 {
                throw IOException("Central directory is empty, can't expand corrupt archive.")
            }
        }
        // the number of entries that the archive states is not looked at
        while signature == 0x02014B50 {
            let madeBy = try reader.u16(at + 4)
            let flags = try reader.u16(at + 8)
            var raw = ZipRaw()
            raw.fat = ((madeBy >> 8) & 15) == 0
            raw.isUtf8 = (flags & 0x0800) != 0
            raw.encrypted = (flags & 1) != 0
            raw.method = try reader.u16(at + 10)
            raw.crc = try reader.u32(at + 16)
            raw.compressedSize = try reader.u32(at + 20)
            raw.size = try reader.u32(at + 24)
            let nameLength = try reader.u16(at + 28)
            let extraLength = try reader.u16(at + 30)
            let commentLength = try reader.u16(at + 32)
            var disk = try reader.u16(at + 34)
            raw.offset = try reader.u32(at + 42) + shift
            raw.rawName = try reader.bytes(at + 46, nameLength)
            raw.name = ZipFile.folders(ZipFile.decode(raw.rawName, raw.isUtf8), raw.fat)
            raw.extra = try reader.bytes(at + 46 + nameLength, extraLength)

            // sizes that need more than 32 bits stand in an extra field, in this order
            if let big = ZipFile.field(raw.extra, 0x0001) {
                let field = ZipReader(big)
                let needSize = raw.size == 0xFFFFFFFF
                let needCompressed = raw.compressedSize == 0xFFFFFFFF
                let needOffset = raw.offset == 0xFFFFFFFF
                let needDisk = disk == 0xFFFF
                var expected = needSize ? 8 : 0
                expected += needCompressed ? 8 : 0
                expected += needOffset ? 8 : 0
                expected += needDisk ? 4 : 0
                if big.count < expected {
                    throw IOException("Central directory zip64 extended information extra field's length doesn't match central directory data.  Expected length "
                        + String(expected) + " but is " + String(big.count))
                }
                var place = 0
                if needSize {
                    raw.size = try field.u64(place)
                    place += 8
                    if raw.size < 0 {
                        throw IOException("broken archive, entry with negative size")
                    }
                }
                if needCompressed {
                    raw.compressedSize = try field.u64(place)
                    place += 8
                    if raw.compressedSize < 0 {
                        throw IOException("broken archive, entry with negative compressed size")
                    }
                }
                if needOffset {
                    raw.offset = try field.u64(place)
                    place += 8
                }
                if needDisk {
                    disk = try field.u32(place)
                }
            }
            if raw.offset < 0 {
                throw IOException("broken archive, entry with negative local file header offset")
            }
            if raw.offset > directory {
                throw IOException("local file header for " + raw.name + " starts after central directory")
            }
            raws.append(raw)
            at += 46 + nameLength + extraLength + commentLength
            signature = try reader.u32(at)
        }

        // the header before the data of each entry says where the data starts
        for raw in raws {
            let nameLength = try reader.u16(raw.offset + 26)
            let extraLength = try reader.u16(raw.offset + 28)
            let start = raw.offset + 30 + nameLength + extraLength
            if start > directory || raw.compressedSize > directory - start {
                throw IOException("data for " + raw.name + " overlaps with central directory.")
            }
            let extra = try reader.bytes(raw.offset + 30 + nameLength, extraLength)
            var name = raw.name
            if !raw.isUtf8 {
                // the field before the data goes before the one in the directory, even when it is no use
                let here = ZipFile.field(extra, 0x7075) != nil
                if let b = ZipFile.unicodeName(here ? extra : raw.extra, raw.rawName) {
                    name = ZipFile.folders(b, raw.fat)
                }
            }
            // of several entries with the same name the first is the one that is found
            if self.byName[name] == nil {
                self.byName[name] = self.all.count
            }
            let entry = ZipEntry(name, raw.size, raw.compressedSize, raw.method, raw.encrypted, UInt32(raw.crc), start)
            self.all.append(entry)
        }
    }

    /** The entries in the order of the directory of the archive. */
    public func entries() -> JList<ZipEntry> {
        return JList<ZipEntry>(self.all)
    }

    public func getEntry(_ name: String) -> ZipEntry? {
        guard let at = self.byName[name] else {
            return nil
        }
        return self.all[at]
    }

    /**
     * The content of an entry; an `IOException` when it is damaged, encrypted, compressed in a way
     * that is not known here, or larger than `limit`. As in Java, neither its check sum nor its
     * stated size is compared.
     */
    public func read(_ entry: ZipEntry, _ limit: Int) throws -> [UInt8] {
        if entry.encrypted {
            throw IOException("Unsupported feature encryption used in entry " + entry.name)
        }
        let from = entry.dataOffset
        // checked when the archive was opened; checked again for an entry of another archive
        if from < 0 || from > self.data.count || entry.compressedSize < 0 || entry.compressedSize > self.data.count - from {
            throw IOException("Truncated ZIP file")
        }
        let to = from + entry.compressedSize
        if entry.method == 0 {
            if entry.compressedSize > limit {
                throw IOException("The entry " + entry.name + " has more than " + String(limit) + " bytes")
            }
            return [UInt8](self.data[from..<to])
        }
        if entry.method == 8 {
            // the library hands one zero byte on after the data
            return try JZip.inflateFrom(self.data, from, to, limit, 1).bytes
        }
        // PORT: the library also reads the methods 1 (unshrink), 6 (implode), 9 (deflate64) and 12
        // (bzip2), which no workbook uses; and it names the method in this message
        throw IOException("Unsupported compression method " + String(entry.method) + " used in entry " + entry.name)
    }

    // ------------------------------------------------------------------ inside

    /** The place of the end record: the last one in the file, a comment of up to 65535 bytes may follow it. */
    private static func findEnd(_ reader: ZipReader) throws -> Int {
        let data = reader.data
        var at = data.count - 22
        let stop = Swift.max(0, data.count - 22 - 65535)
        while at >= stop {
            if data[at] == 0x50 && data[at + 1] == 0x4B && data[at + 2] == 0x05 && data[at + 3] == 0x06 {
                return at
            }
            at -= 1
        }
        throw IOException("Archive is not a ZIP archive")
    }

    /** Whether the locator of a zip64 end record stands before the end record. */
    private static func hasZip64(_ reader: ZipReader, _ end: Int) throws -> Bool {
        if end <= 20 {
            return false
        }
        return try reader.u32(end - 20) == 0x07064B50
    }

    /** The content of the first extra field of a kind; nil when there is none. A field that does not fit ends the search. */
    private static func field(_ extra: [UInt8], _ kind: Int) -> [UInt8]? {
        var at = 0
        while at <= extra.count - 4 {
            let id = Int(extra[at]) + Int(extra[at + 1]) * 256
            let length = Int(extra[at + 2]) + Int(extra[at + 3]) * 256
            if length > extra.count - at - 4 {
                return nil
            }
            if id == kind {
                return [UInt8](extra[(at + 4)..<(at + 4 + length)])
            }
            at += 4 + length
        }
        return nil
    }

    /** The name in Unicode that an extra field gives; nil when there is none, or when it was made for another name. */
    private static func unicodeName(_ extra: [UInt8], _ rawName: [UInt8]) -> String? {
        guard let f = ZipFile.field(extra, 0x7075) else {
            return nil
        }
        if f.count < 5 || f[0] != 1 {
            return nil
        }
        let low: Int = Int(f[1]) + Int(f[2]) * 256
        let high: Int = Int(f[3]) + Int(f[4]) * 256
        let sum: Int = low + high * 65536
        if sum != Int(JZip.crc32(rawName)) {
            return nil
        }
        return String(decoding: f[5..<f.count], as: UTF8.self)
    }

    /** A name without the UTF-8 flag is read as UTF-8 all the same, as the library does. */
    private static func decode(_ raw: [UInt8], _ utf8: Bool) -> String {
        let text = String(decoding: raw, as: UTF8.self)
        if utf8 || [UInt8](text.utf8) == raw {
            return text
        }
        // PORT: the library puts a replacement character for each byte that is not UTF-8; here the
        // name is read in the character set of MS-DOS (437), which the format prescribes
        var units: [UInt16] = []
        for x in raw {
            units.append(x < 128 ? UInt16(x) : ZipFile.CP437[Int(x) - 128])
        }
        return String(decoding: units, as: UTF16.self)
    }

    private static func folders(_ name: String, _ fat: Bool) -> String {
        if fat && !name.utf8.contains(47) && name.utf8.contains(92) {
            return name.jReplace("\\", "/")
        }
        return name
    }

    private static let CP437: [UInt16] = [
        0x00C7, 0x00FC, 0x00E9, 0x00E2, 0x00E4, 0x00E0, 0x00E5, 0x00E7, 0x00EA, 0x00EB, 0x00E8, 0x00EF, 0x00EE, 0x00EC, 0x00C4, 0x00C5,
        0x00C9, 0x00E6, 0x00C6, 0x00F4, 0x00F6, 0x00F2, 0x00FB, 0x00F9, 0x00FF, 0x00D6, 0x00DC, 0x00A2, 0x00A3, 0x00A5, 0x20A7, 0x0192,
        0x00E1, 0x00ED, 0x00F3, 0x00FA, 0x00F1, 0x00D1, 0x00AA, 0x00BA, 0x00BF, 0x2310, 0x00AC, 0x00BD, 0x00BC, 0x00A1, 0x00AB, 0x00BB,
        0x2591, 0x2592, 0x2593, 0x2502, 0x2524, 0x2561, 0x2562, 0x2556, 0x2555, 0x2563, 0x2551, 0x2557, 0x255D, 0x255C, 0x255B, 0x2510,
        0x2514, 0x2534, 0x252C, 0x251C, 0x2500, 0x253C, 0x255E, 0x255F, 0x255A, 0x2554, 0x2569, 0x2566, 0x2560, 0x2550, 0x256C, 0x2567,
        0x2568, 0x2564, 0x2565, 0x2559, 0x2558, 0x2552, 0x2553, 0x256B, 0x256A, 0x2518, 0x250C, 0x2588, 0x2584, 0x258C, 0x2590, 0x2580,
        0x03B1, 0x00DF, 0x0393, 0x03C0, 0x03A3, 0x03C3, 0x00B5, 0x03C4, 0x03A6, 0x0398, 0x03A9, 0x03B4, 0x221E, 0x03C6, 0x03B5, 0x2229,
        0x2261, 0x00B1, 0x2265, 0x2264, 0x2320, 0x2321, 0x00F7, 0x2248, 0x00B0, 0x2219, 0x00B7, 0x221A, 0x207F, 0x00B2, 0x25A0, 0x00A0
    ]
}

/** Writes an archive: every entry deflated, all with the same date, so that the same content gives the same bytes. */
public final class ZipWriter {
    private var out: [UInt8] = []
    private var directory: [UInt8] = []
    private var count: Int = 0

    public init() {
    }

    public func add(_ name: String, _ data: [UInt8]) {
        let rawName = [UInt8](name.utf8)
        let packed = JZip.deflate(data)
        // the flag says that the name is UTF-8; it is only set when that makes a difference
        let flags = rawName.contains(where: { $0 >= 128 }) ? 0x0800 : 0
        var head: [UInt8] = []
        ZipWriter.u16(&head, 20)
        ZipWriter.u16(&head, flags)
        ZipWriter.u16(&head, 8)
        // 1980-01-01 00:00
        ZipWriter.u16(&head, 0)
        ZipWriter.u16(&head, 0x0021)
        ZipWriter.u32(&head, Int(JZip.crc32(data)))
        ZipWriter.u32(&head, packed.count)
        ZipWriter.u32(&head, data.count)
        ZipWriter.u16(&head, rawName.count)
        ZipWriter.u16(&head, 0)

        let offset = self.out.count
        ZipWriter.u32(&self.out, 0x04034B50)
        self.out.append(contentsOf: head)
        self.out.append(contentsOf: rawName)
        self.out.append(contentsOf: packed)

        ZipWriter.u32(&self.directory, 0x02014B50)
        ZipWriter.u16(&self.directory, 20)
        self.directory.append(contentsOf: head)
        // no comment, first disk, no attributes
        ZipWriter.u16(&self.directory, 0)
        ZipWriter.u16(&self.directory, 0)
        ZipWriter.u16(&self.directory, 0)
        ZipWriter.u32(&self.directory, 0)
        ZipWriter.u32(&self.directory, offset)
        self.directory.append(contentsOf: rawName)
        self.count += 1
    }

    /** The whole archive with the entries added so far. */
    public func finish() -> [UInt8] {
        var all = self.out
        all.append(contentsOf: self.directory)
        ZipWriter.u32(&all, 0x06054B50)
        ZipWriter.u32(&all, 0)
        ZipWriter.u16(&all, self.count)
        ZipWriter.u16(&all, self.count)
        ZipWriter.u32(&all, self.directory.count)
        ZipWriter.u32(&all, self.out.count)
        ZipWriter.u16(&all, 0)
        return all
    }

    private static func u16(_ to: inout [UInt8], _ v: Int) {
        to.append(UInt8(v & 255))
        to.append(UInt8((v >> 8) & 255))
    }

    private static func u32(_ to: inout [UInt8], _ v: Int) {
        ZipWriter.u16(&to, v & 65535)
        ZipWriter.u16(&to, (v >> 16) & 65535)
    }
}
