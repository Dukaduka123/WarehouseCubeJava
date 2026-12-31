import Foundation
#if canImport(Glibc)
import Glibc
#else
import Darwin
#endif

/**
 * What the application keeps on this computer between sessions, and the project file format.
 *
 * - `WarehouseCubeApp/prefs.json` in the Application Support folder: preferences and the
 *   recent-projects list
 * - `WarehouseCubeApp/trucks.json` there: truck configurations the user saved
 * - `*.warehousecube`: a project: plain JSON, versioned, validated on opening
 *
 * Nothing is stored anywhere else and nothing leaves the computer.
 */
// PORT: a `java.nio.file.Path` is a `String` here, in the form Java's `Path.toString()` gives it
// (no doubled separators, none at the end). The separator is always "/".
// PORT: the replaceable statics are `volatile` in Java. Here they are plain: set them before the
// work on other threads begins.
public enum Storage {

    public static let PROJECT_FORMAT: String = "warehousecube-project"
    /** 2: packing status, pallets, consolidations, pallet loading plan. */
    public static let PROJECT_VERSION: Int = 2
    public static let PROJECT_EXTENSION: String = ".warehousecube"
    public static let MAX_PROJECT_BYTES: Int = 200 * 1024 * 1024
    public static let MAX_RECENT: Int = 10
    public static let LENGTH_UNITS: JList<String> = JList<String>.of("in", "ft", "cm", "mm", "m")
    public static let WEIGHT_UNITS: JList<String> = JList<String>.of("lb", "kg")
    /** The version of the application, written into every project file. */
    public static let APP_VERSION: String = "1.1.1"

    // PORT: Java always starts light. A phone, a tablet and a Mac have a setting of their own for this,
    // which is followed until a theme is chosen. Elsewhere (the tests on Linux) as in Java.
    #if os(iOS) || os(macOS)
    private static let START_THEME: String = "system"
    #else
    private static let START_THEME: String = "light"
    #endif

    /** The preferences that are kept, with their starting values. Take a copy with `defaultPrefs()`. */
    // PORT: Java makes the map unmodifiable. Here nothing stops a change: nobody may make one.
    public static let DEFAULT_PREFS: PyDict = defaultPrefs()

    /** A fresh copy of the starting preferences. */
    public static func defaultPrefs() -> PyDict {
        let units: PyDict = Py.dict("length", "in", "weight", "lb")
        return Py.dict("units", units, "theme", START_THEME, "viewer", PyDict())
    }

    /**
     * The presets the application offers (key and label, in the order they are shown), from the
     * reference data: typical inside dimensions. Real equipment differs, which is why every value
     * can be edited and a truck is "unverified" until someone says it was measured.
     */
    public static let PRESET_ORDER: JList<JList<String>> = {
        let out = JList<JList<String>>()
        out.add(JList<String>.of("dry_van_53", "53 ft dry van"))
        out.add(JList<String>.of("dry_van_48", "48 ft dry van"))
        out.add(JList<String>.of("pup_28", "28 ft pup trailer"))
        out.add(JList<String>.of("straight_truck_26", "26 ft box truck"))
        out.add(JList<String>.of("reefer_53", "53 ft refrigerated trailer"))
        out.add(JList<String>.of("box_truck_16", "16 ft box truck"))
        out.add(JList<String>.of("cargo_van", "Cargo van"))
        out.add(JList<String>.of("container_20", "20 ft shipping container"))
        out.add(JList<String>.of("container_40", "40 ft shipping container"))
        out.add(JList<String>.of("container_40hc", "40 ft high-cube container"))
        out.add(JList<String>.of("eu_semi_136", "13.6 m European semi-trailer"))
        return out
    }()

    // ------------------------------------------------------------- what the surroundings supply

    /** Estimates the size of every pallet whose contents changed since its last estimate, in place. */
    // PORT: a functional interface: Java's `estimates.refresh(project)` is `try estimates(project)`.
    public typealias PalletEstimates = (PyDict) throws -> Void

    /**
     * Checks a stored pallet loading plan again from its coordinates. Returns false, and marks the
     * plan invalid in place, when it no longer passes.
     */
    // PORT: a functional interface: Java's `check.recheck(record)` is `try check(record)`.
    public typealias LoadPlanCheck = (PyDict) throws -> Bool

    private static var palletEstimates: PalletEstimates? = nil
    private static var loadPlanCheck: LoadPlanCheck? = nil

    /**
     * Connects the two steps of opening a project that belong to the pallet arranging and the
     * pallet loading rules. Must be called once before a project is opened or re-checked.
     */
    public static func wire(_ estimates: PalletEstimates?, _ check: LoadPlanCheck?) {
        palletEstimates = estimates
        loadPlanCheck = check
    }

    /** Environment variables by name. */
    static var environment: (String) -> String? = { (name: String) -> String? in
        return Storage.systemEnvironment(name)
    }

    // PORT: Java's `System::getenv`, with one difference: where the system names no `APPDATA` (it
    // does so on Windows only), the app's Application Support folder stands for it, so that the data
    // folder is `Application Support/WarehouseCubeApp`. The home folder of an app on an iPhone
    // cannot be written to, so the `.config` in it that Java would use is no choice.
    static func systemEnvironment(_ name: String) -> String? {
        if let v = ProcessInfo.processInfo.environment[name] {
            return v
        }
        if name == "APPDATA" {
            let folders: [URL] = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)
            return folders.first?.path
        }
        return nil
    }

    /**
     * Use this folder as the data folder from now on, as if `WAREHOUSECUBE_DATA_DIR` named
     * it. For a run that must not touch the user's preferences (the self-test of the program).
     */
    public static func useDataDir(_ folder: String) throws {
        let fixed: String = try pathOf(folder)
        let before: (String) -> String? = environment
        environment = { (name: String) -> String? in
            return name == "WAREHOUSECUBE_DATA_DIR" ? fixed : before(name)
        }
    }

    /** The time written as `saved_at`. */
    static var clock: () -> Date = { Date() }
    /** 32 random hexadecimal digits for new identifiers. */
    static var randomHex: () -> String = { jRandomHex() }

    // PORT: Java keeps a `DateTimeFormatter` here, `TIMESTAMP`, with the pattern
    // "uuuu-MM-dd'T'HH:mm:ss'+00:00'" in universal time; the text is built by hand in `now`.

    /** The current time in UTC to the second: `2026-01-31T12:00:00+00:00`. */
    private static func now() -> String {
        let seconds: Int = jLong(clock().timeIntervalSince1970.rounded(.down))
        let days: Int = jFloorDiv(seconds, 86400)
        let rest: Int = jFloorMod(seconds, 86400)
        // the day of the calendar from the number of days since 1970-01-01, in eras of 400 years
        // that begin on the first of March
        let z: Int = days + 719468
        let era: Int = jFloorDiv(z, 146097)
        let doe: Int = z - era * 146097
        let yoe: Int = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        let doy: Int = doe - (365 * yoe + yoe / 4 - yoe / 100)
        let mp: Int = (5 * doy + 2) / 153
        let day: Int = doy - (153 * mp + 2) / 5 + 1
        let month: Int = mp < 10 ? mp + 3 : mp - 9
        let year: Int = yoe + era * 400 + (month <= 2 ? 1 : 0)
        let date: String = jPad(year, 4) + "-" + jPad(month, 2) + "-" + jPad(day, 2)
        let time: String = jPad(rest / 3600, 2) + ":" + jPad(rest / 60 % 60, 2) + ":" + jPad(rest % 60, 2)
        return date + "T" + time + "+00:00"
    }

    // ----------------------------------------------------------------------------- presets

    public static func presets() throws -> PyList {
        let out = PyList()
        for entry in PRESET_ORDER {
            let key: String = entry.get(0)
            let label: String = entry.get(1)
            let p: PyDict = try jNeed(Presets.PRESETS_BY_KEY.get(key))
            let truck: PyDict = try Planner.normalizeTruck(Py.dict(
                    "preset", key, "verified", false,
                    "length_cm", p.get("length_cm"), "width_cm", p.get("width_cm"), "height_cm", p.get("height_cm"),
                    "max_payload_kg", p.get("max_payload_kg"), "door_width_cm", p.get("door_width_cm"),
                    "door_height_cm", p.get("door_height_cm"), "front_support_cm", p.get("front_support_cm"),
                    "rear_support_cm", p.get("rear_support_cm"), "axle_count", p.get("axle_count")))
            let noFront: Bool = truck.get("front_support_cm") == nil
            let noRear: Bool = truck.get("rear_support_cm") == nil
            if noFront != noRear {
                truck.put("front_support_cm", nil)
                truck.put("rear_support_cm", nil)
            }
            truck.remove("id")
            truck.remove("name")
            out.add(Py.dict("key", key, "label", label, "note", p.get("note"), "native_units", p.get("native_units"),
                    "truck", truck))
        }
        return out
    }

    // ----------------------------------------------------------------- paths and files of the system

    /** The text is no path at all: Java's `InvalidPathException`. */
    public final class InvalidPathException: IllegalArgumentException {
    }

    /** Bytes that are not the text they should be: Java's `CharacterCodingException`. */
    public final class CharacterCodingException: IOException {
    }

    /**
     * An operation on a file that the system refused: Java's `FileSystemException` with its
     * subclasses `AccessDeniedException`, `NoSuchFileException` and `FileAlreadyExistsException`
     * (which carry no reason).
     */
    // PORT: one class with the system's error number in place of the four; `isAccessDenied` and the
    // others say which of them Java would have thrown.
    public final class FileSystemException: IOException {
        public let file: String
        /** The second file of the operation: the target of a move. */
        public let otherFile: String?
        /** The system's words; nil for the three kinds that have an exception of their own in Java. */
        public let reason: String?
        /** The `errno` of the system. */
        public let code: Int32

        public init(_ code: Int32, _ file: String, _ otherFile: String?) {
            let named: Bool = code == EACCES || code == ENOENT || code == EEXIST
            let words: String? = named ? nil : String(cString: strerror(code))
            var text: String = file
            if let other = otherFile {
                text += " -> " + other
            }
            if let w = words {
                text += ": " + w
            }
            self.code = code
            self.file = file
            self.otherFile = otherFile
            self.reason = words
            super.init(text, nil)
        }

        public var isAccessDenied: Bool {
            return code == EACCES
        }

        public var isNoSuchFile: Bool {
            return code == ENOENT
        }

        public var isFileAlreadyExists: Bool {
            return code == EEXIST
        }
    }

    private static let SLASH: UInt8 = 47                     // '/'

    // PORT: helper. Java's `Path.of(text).toString()`; nil where Java throws an InvalidPathException.
    // The bytes are looked at, not Swift's characters: a "/" before a combining mark is a separator too.
    private static func pathOrNil(_ text: String) -> String? {
        var out: [UInt8] = []
        for c in text.utf8 {
            if c == 0 {
                return nil
            }
            if c == SLASH && out.last == SLASH {
                continue
            }
            out.append(c)
        }
        if out.count > 1 && out.last == SLASH {
            out.removeLast()
        }
        return String(decoding: out, as: UTF8.self)
    }

    // PORT: helper. Java's `Path.of(text)`.
    private static func pathOf(_ text: String) throws -> String {
        guard let p = pathOrNil(text) else {
            throw InvalidPathException("Nul character not allowed: " + text)
        }
        return p
    }

    // PORT: helper. Java's `path.resolve(other)`, both already paths.
    private static func resolve(_ path: String, _ other: String) -> String {
        if other.isEmpty {
            return path
        }
        if path.isEmpty || other.utf8.first == SLASH {
            return other
        }
        return path.utf8.last == SLASH ? path + other : path + "/" + other
    }

    // PORT: helper. Java's `path.toAbsolutePath()`.
    private static func absolute(_ path: String) -> String {
        if path.utf8.first == SLASH {
            return path
        }
        return resolve(FileManager.default.currentDirectoryPath, path)
    }

    // PORT: helper. Java's `path.getParent()`: nil for the root and for a single name.
    private static func parentOf(_ path: String) -> String? {
        let u: [UInt8] = Array(path.utf8)
        guard let at = u.lastIndex(of: SLASH) else {
            return nil
        }
        if at == 0 {
            return u.count > 1 ? "/" : nil
        }
        return String(decoding: u[0..<at], as: UTF8.self)
    }

    // PORT: helper. Java's `path.getFileName()`: nil for the root.
    private static func lastName(_ path: String) -> String? {
        let u: [UInt8] = Array(path.utf8)
        guard let at = u.lastIndex(of: SLASH) else {
            return path
        }
        return u.count > 1 ? String(decoding: u[(at + 1)...], as: UTF8.self) : nil
    }

    // PORT: helper. Java's `path.normalize()` for an absolute path: without `.` and `..`.
    private static func normalized(_ path: String) -> String {
        var names: [String] = []
        for part in path.utf8.split(separator: SLASH) {
            let name = String(decoding: part, as: UTF8.self)
            if name == "." {
                continue
            }
            if name == ".." {
                if !names.isEmpty {
                    names.removeLast()
                }
                continue
            }
            names.append(name)
        }
        return "/" + names.joined(separator: "/")
    }

    // PORT: helper. Java's `path.toRealPath()`; nil where Java throws.
    private static func realPath(_ path: String) -> String? {
        guard let found = realpath(path, nil) else {
            return nil
        }
        defer {
            free(found)
        }
        return String(cString: found)
    }

    // PORT: helper. Java's `Files.isDirectory(path)`: links are followed.
    private static func isDirectory(_ path: String) -> Bool {
        var info = stat()
        if stat(path, &info) != 0 {
            return false
        }
        return (info.st_mode & S_IFMT) == S_IFDIR
    }

    // PORT: helper. Java's `Files.exists(path)`: links are followed.
    private static func isThere(_ path: String) -> Bool {
        return access(path.isEmpty ? "." : path, F_OK) == 0
    }

    // PORT: helper. Java's `Files.createDirectories(path)`.
    private static func createDirectories(_ path: String) throws {
        let full: String = absolute(path)
        var missing: [String] = []
        var at: String? = full
        while let p = at {
            if isThere(p) {
                break
            }
            missing.append(p)
            at = parentOf(p)
        }
        for p in missing.reversed() {
            if mkdir(p, 0o777) != 0 {
                let code: Int32 = errno
                // another program may have made it in the meantime
                if code != EEXIST || !isDirectory(p) {
                    throw FileSystemException(code, p, nil)
                }
            }
        }
        if !isDirectory(full) {
            throw FileSystemException(EEXIST, full, nil)
        }
    }

    // PORT: helper. Java's `Files.createTempFile(parent, ".~", ".tmp")`: a new, empty file that only
    // its owner may read. It is handed out open for writing. The random part does not come from
    // `randomHex`, which gives the identifiers.
    private static func createTempFile(_ parent: String) throws -> (path: String, file: Int32) {
        while true {
            let path: String = resolve(parent, ".~" + String(UInt64.random(in: 0...UInt64.max)) + ".tmp")
            let file: Int32 = open(path, O_WRONLY | O_CREAT | O_EXCL, 0o600)
            if file >= 0 {
                return (path: path, file: file)
            }
            let code: Int32 = errno
            if code != EEXIST && code != EINTR {
                throw FileSystemException(code, path, nil)
            }
        }
    }

    // PORT: helper. The loop over `FileChannel.write`.
    private static func writeAll(_ file: Int32, _ data: [UInt8], _ path: String) throws {
        try data.withUnsafeBytes { (buffer: UnsafeRawBufferPointer) throws -> Void in
            guard let start = buffer.baseAddress else {
                return
            }
            var at: Int = 0
            while at < buffer.count {
                let n: Int = write(file, start + at, buffer.count - at)
                if n < 0 {
                    let code: Int32 = errno
                    if code == EINTR {
                        continue
                    }
                    throw FileSystemException(code, path, nil)
                }
                at += n
            }
        }
    }

    // PORT: helper. Java's `FileChannel.force(true)`: the bytes are on the disk afterwards. On Apple's
    // systems `fsync` leaves them in the memory of the disk; Java asks for the full flush there too.
    private static func force(_ file: Int32, _ path: String) throws {
        #if canImport(Darwin)
        if fcntl(file, F_FULLFSYNC) == 0 {
            return
        }
        #endif
        while fsync(file) != 0 {
            let code: Int32 = errno
            if code != EINTR {
                throw FileSystemException(code, path, nil)
            }
        }
    }

    // -------------------------------------------------------------------------- the data folder

    private static func env(_ name: String) -> String? {
        guard let v = environment(name), !v.isEmpty else {
            return nil
        }
        return v
    }

    // PORT: the branch for Windows (USERPROFILE, HOMEDRIVE and HOMEPATH) is left out.
    private static func home() throws -> String {
        return try pathOf(env("HOME") ?? NSHomeDirectory())
    }

    /**
     * The folder of the preferences and the saved trucks, created when it is not there:
     * `WAREHOUSECUBE_DATA_DIR` when that is set, otherwise `WarehouseCubeApp` under
     * `APPDATA` (or under `.config` in the home folder where there is no `APPDATA`).
     */
    // PORT: `APPDATA` is the Application Support folder unless it is set: see `systemEnvironment`.
    public static func dataDir() throws -> String {
        let path: String
        if let override = env("WAREHOUSECUBE_DATA_DIR") {
            path = try pathOf(override)
        } else {
            let base: String
            if let appData = env("APPDATA") {
                base = try pathOf(appData)
            } else {
                base = resolve(try home(), ".config")
            }
            path = resolve(base, "WarehouseCubeApp")
        }
        do {
            try createDirectories(path)
        } catch let e as IOException {
            throw UncheckedIOException(e.description, e)
        }
        return path
    }

    /** The document in a file, or `otherwise` when the file cannot be read or is not JSON. */
    static func readJson(_ path: String, _ otherwise: Any?) throws -> Any? {
        do {
            return try parse(decode(jReadBytes(path), 0))
        } catch let e as JException where e is IOException || e is Json.JsonError {
            return otherwise
        }
    }

    private static func decode(_ data: [UInt8], _ from: Int) throws -> String {
        // PORT: Swift replaces what is no UTF-8 where Java's decoder reports it. A replaced byte
        // changes the bytes of the text, so the text is good when it has the bytes it came from.
        let text = String(decoding: data[from...], as: UTF8.self)
        if !text.utf8.elementsEqual(data[from...]) {
            throw CharacterCodingException("the bytes are not UTF-8")
        }
        return text
    }

    // PORT: not in the Java. Lists and objects within each other deeper than this are refused as
    // damaged: Java ends such a document with a StackOverflowError that can be caught, in Swift the
    // reader (and everything that walks through the document) would end the app. No file of the
    // program comes near it.
    private static let MAX_DEPTH: Int = 400

    /**
     * Reads JSON text as the stored files are read: strictly. A control character inside a text
     * and a number with leading zeros are not JSON, and a file that has one is not accepted.
     */
    private static func parse(_ text: String) throws -> Any? {
        let u: [UInt16] = Array(text.utf16)
        let blank: UInt16 = 32
        var inText: Bool = false
        var depth: Int = 0
        var i: Int = 0
        while i < u.count {
            let c: UInt16 = u[i]
            if inText {
                if c < 0x20 {
                    throw Json.JsonError("Invalid control character at position " + String(i))
                }
                if c == 92 {                                 // '\\'
                    i += 1
                } else if c == 34 {                          // '"'
                    inText = false
                }
            } else if c == 34 {                              // '"'
                inText = true
            } else if c == 91 || c == 123 {                  // '[', '{'
                depth += 1
                if depth > MAX_DEPTH {
                    throw Json.JsonError("Nested too deeply at position " + String(i))
                }
            } else if c == 93 || c == 125 {                  // ']', '}'
                depth -= 1
            } else if c == 48 && i + 1 < u.count && jIsDigit(u[i + 1]) {     // '0'
                var before: UInt16 = i > 0 ? u[i - 1] : blank
                if before == 43 || before == 45 {            // '+', '-'
                    let sign: UInt16 = i > 1 ? u[i - 2] : blank
                    before = isExponent(sign) ? sign : blank
                }
                if !(jIsDigit(before) || before == 46 || isExponent(before)) {   // '.'
                    throw Json.JsonError("Leading zero at position " + String(i))
                }
            }
            i += 1
        }
        return try Json.loads(text)
    }

    private static func isExponent(_ c: UInt16) -> Bool {
        return c == 101 || c == 69                           // 'e', 'E'
    }

    /** Write next to the target and rename, so a crash never leaves half a file. */
    public static func writeAtomic(_ path: String, _ data: [UInt8]) throws {
        let target: String = try pathOf(path)
        let parent: String = try jNeed(parentOf(absolute(target)))
        try createDirectories(parent)
        let tmp: (path: String, file: Int32) = try createTempFile(parent)
        do {
            do {
                try writeAll(tmp.file, data, tmp.path)
                try force(tmp.file, tmp.path)
            } catch {
                _ = close(tmp.file)
                throw error
            }
            if close(tmp.file) != 0 {
                throw FileSystemException(errno, tmp.path, nil)
            }
            if rename(tmp.path, target) != 0 {
                throw FileSystemException(errno, tmp.path, target)
            }
        } catch {
            // whether this works or not: the failure that is reported is the one of the writing
            _ = unlink(tmp.path)
            throw error
        }
    }

    static func writeJson(_ path: String, _ value: Any?) throws {
        do {
            let text: String = try Json.dumps(value, Json.style().indent(1))
            try writeAtomic(path, jUtf8(text))
        } catch let e as IOException {
            throw UncheckedIOException(e.description, e)
        }
    }

    // PORT: helpers. Java's `v instanceof Map<?, ?>` and `v instanceof List<?>`.
    private static func isMap(_ v: Any?) -> Bool {
        return jValue(v) is AnyJMap
    }

    private static func isList(_ v: Any?) -> Bool {
        return jValue(v) is AnyJList
    }

    // PORT: helper. `Values.eq`, with texts compared by their bytes: Swift takes two spellings of an
    // accented letter for the same text, which Java does not.
    private static func same(_ a: Any?, _ b: Any?) throws -> Bool {
        if let x = jValue(a) as? String, let y = jValue(b) as? String {
            return x.utf8.elementsEqual(y.utf8)
        }
        return try Values.eq(a, b)
    }

    /** What a loop over a document value goes through: the items of a list, the keys of an object, the characters of a text. */
    private static func each(_ v: Any?) throws -> PyList {
        let x: Any? = jValue(v)
        if x is AnyJList {
            return try Py.list(x)
        }
        if let m = x as? AnyJMap {
            let out = PyList()
            for k in m.anyKeys() {
                out.add(k.base)
            }
            return out
        }
        if let s = x as? String {
            let out = PyList()
            for c in jCodePoints(s) {
                out.add(jFromCodePoint(c))
            }
            return out
        }
        throw Values.Refused("a list was expected, not " + Values.repr(v))
    }

    /** Is the value one of the texts? Lists and objects cannot be looked up at all. */
    private static func among(_ v: Any?, _ texts: JSet<String>) throws -> Bool {
        if isList(v) || isMap(v) {
            throw ClassCastException("a text was expected, not " + Values.repr(v))
        }
        if let s = jValue(v) as? String {
            return texts.contains(s)
        }
        return false
    }

    private static func first(_ s: String, _ codePoints: Int) -> String {
        let points: String.UnicodeScalarView = s.unicodeScalars
        if points.count <= codePoints {
            return s
        }
        var out = String.UnicodeScalarView()
        out.append(contentsOf: points.prefix(codePoints))
        return String(out)
    }

    // ------------------------------------------------------------------------ preferences

    public static func getPrefs() throws -> PyDict {
        let stored: PyDict = try Py.map(readJson(resolve(dataDir(), "prefs.json"), PyDict()))
        let prefs: PyDict = defaultPrefs()
        for e in stored.entrySet() {
            if DEFAULT_PREFS.containsKey(e.key) {
                prefs.put(e.key, e.value)
            }
        }
        let units: PyDict = try isMap(prefs.get("units")) ? Py.map(prefs.get("units")) : PyDict()
        prefs.put("units", cleanUnits(units))
        var known: Bool = false
        if let theme = prefs.get("theme") as? String {
            known = JList<String>.of("light", "dark", "system").contains(theme)
        }
        if !known {
            prefs.put("theme", START_THEME)
        }
        if !isMap(prefs.get("viewer")) {
            prefs.put("viewer", PyDict())
        }
        return prefs
    }

    private static func cleanUnits(_ units: PyDict) -> PyDict {
        var length: String = "in"
        if let s = units.get("length") as? String, LENGTH_UNITS.contains(s) {
            length = s
        }
        var weight: String = "lb"
        if let s = units.get("weight") as? String, WEIGHT_UNITS.contains(s) {
            weight = s
        }
        return Py.dict("length", length, "weight", weight)
    }

    /**
     * Stores the given preferences (only the known ones; an object is merged into the stored
     * object of the same name) and returns the preferences as they now are.
     */
    public static func setPrefs(_ changes: PyDict?) throws -> PyDict {
        let path: String = resolve(try dataDir(), "prefs.json")
        let read: Any? = try readJson(path, PyDict())
        let stored: PyDict = try isMap(read) ? Py.map(read) : PyDict()
        if let given = changes {
            for e in given.entrySet() {
                let key: String = e.key
                let value: Any? = e.value
                if DEFAULT_PREFS.containsKey(key) {
                    if isMap(value) && isMap(stored.get(key)) {
                        let merged = PyDict(try Py.map(stored.get(key)))
                        merged.putAll(try Py.map(value))
                        stored.put(key, merged)
                    } else {
                        stored.put(key, value)
                    }
                }
            }
        }
        try writeJson(path, stored)
        return try getPrefs()
    }

    // -------------------------------------------------------------------- recent projects

    /** The last component of a path without its extension. */
    static func stem(_ path: String) -> String {
        let name: String = fileName(path)
        let i: Int = name.jLastIndexOf(UInt16(46))           // '.'
        return 0 < i && i < name.jLength() - 1 ? name.jSubstring(0, i) : name
    }

    // PORT: the branch for Windows (drives, shares and backslashes) is left out.
    private static func fileName(_ path: String) -> String {
        var name: String = ""
        for part in path.jSplit("/") {
            if !part.isEmpty && part != "." {
                name = part
            }
        }
        return name
    }

    private static func exists(_ path: String) -> Bool {
        guard let p = pathOrNil(path) else {
            return false
        }
        return isThere(p)
    }

    /**
     * The full path of a file as it is on the disk: absolute, without `.` and `..`,
     * links followed and names in the spelling of the disk as far as the path exists.
     */
    public static func resolved(_ path: String) -> String {
        guard let given = pathOrNil(path) else {
            return path
        }
        let p: String = normalized(absolute(given))
        var tail: [String] = []
        var at: String? = p
        while let a = at {
            if var real = realPath(a) {
                for name in tail {
                    real = resolve(real, name)
                }
                return real
            }
            guard let name = lastName(a) else {
                break
            }
            tail.insert(name, at: 0)
            at = parentOf(a)
        }
        return p
    }

    public static func getRecent() throws -> PyList {
        let stored: Any? = try readJson(resolve(dataDir(), "prefs.json"), PyDict())
        let out = PyList()
        if isMap(stored) {
            let s: PyDict = try Py.map(stored)
            let rows: PyList = try s.containsKey("recent") ? each(s.get("recent")) : PyList()
            for item in rows {
                if !isMap(item) {
                    continue
                }
                let r: PyDict = try Py.map(item)
                if Py.truthy(r.get("path")) {
                    let path: String = try Py.s(r.get("path"))
                    let name: Any? = Py.truthy(r.get("name")) ? r.get("name") : stem(path)
                    out.add(Py.dict("path", path, "name", name, "saved_at", r.get("saved_at"), "exists", exists(path)))
                }
            }
        }
        return out.size() > MAX_RECENT ? out.subList(0, MAX_RECENT) : out
    }

    private static func recentWithout(_ stored: PyDict, _ path: String) throws -> PyList {
        let recent = PyList()
        let rows: PyList = try stored.containsKey("recent") ? each(stored.get("recent")) : PyList()
        for r in rows {
            if !isMap(r) {
                continue
            }
            if try !same(Py.map(r).get("path"), path) {
                recent.add(r)
            }
        }
        return recent
    }

    /** Puts a project at the top of the recent list (once, under its full path) and returns the list. */
    public static func addRecent(_ path: String, _ name: Any?) throws -> PyList {
        let file: String = resolve(try dataDir(), "prefs.json")
        let read: Any? = try readJson(file, PyDict())
        let stored: PyDict = try isMap(read) ? Py.map(read) : PyDict()
        let full: String = resolved(path)
        let recent: PyList = try recentWithout(stored, full)
        recent.insert(0, Py.dict("path", full, "name", name, "saved_at", now()))
        stored.put("recent", recent.size() > MAX_RECENT ? recent.subList(0, MAX_RECENT) : recent)
        try writeJson(file, stored)
        return try getRecent()
    }

    public static func removeRecent(_ path: String) throws -> PyList {
        let file: String = resolve(try dataDir(), "prefs.json")
        let read: Any? = try readJson(file, PyDict())
        if isMap(read) {
            let stored: PyDict = try Py.map(read)
            stored.put("recent", try recentWithout(stored, path))
            try writeJson(file, stored)
        }
        return try getRecent()
    }

    // ----------------------------------------------------------------------- saved trucks

    public static func getCustomTrucks() throws -> PyList {
        let stored: Any? = try readJson(resolve(dataDir(), "trucks.json"), PyList())
        let out = PyList()
        if isList(stored) {
            for item in try Py.list(stored) {
                if !isMap(item) {
                    continue
                }
                let row: PyDict = try Py.map(item)
                if Py.truthy(row.get("key")) && isMap(row.get("truck")) {
                    let truck: PyDict = try Planner.normalizeTruck(Py.map(row.get("truck")))
                    truck.remove("id")
                    truck.remove("name")
                    let key: String = Values.str(row.get("key"))
                    let label: String = Py.truthy(row.get("label")) ? Values.str(row.get("label")) : "Saved truck"
                    out.add(Py.dict("key", key, "label", label, "truck", truck))
                }
            }
        }
        return out
    }

    /**
     * Saves a truck configuration under a name: over the saved truck with the given key, or as a
     * new one. The truck must be usable.
     */
    public static func saveCustomTruck(_ label: Any?, _ truck: PyDict?, _ key: Any?) throws -> PyList {
        let name: String = try Values.strip(Py.truthy(label) ? Py.s(label) : "")
        if name.isEmpty {
            throw Planner.PlanError("Give the saved truck a name.")
        }
        let t: PyDict = try Planner.normalizeTruck(truck)
        let problems: PyList = try Planner.truckProblems(t)
        if !problems.isEmpty() {
            throw Planner.PlanError(try Py.sN(Py.map(problems.get(0)).get("message")))
        }
        let rows: PyList = try getCustomTrucks()
        let entryKey: Any? = Py.truthy(key) ? key : "c-" + randomHex().jSubstring(0, 8)
        let entry: PyDict = Py.dict("key", entryKey, "label", first(name, 80), "truck", t)
        var replaced: Bool = false
        for i in 0..<rows.size() {
            if try same(Py.map(rows.get(i)).get("key"), entry.get("key")) {
                rows.set(i, entry)
                replaced = true
            }
        }
        if !replaced {
            rows.add(entry)
        }
        try writeJson(resolve(dataDir(), "trucks.json"), rows)
        return try getCustomTrucks()
    }

    public static func deleteCustomTruck(_ key: Any?) throws -> PyList {
        let rows = PyList()
        for r in try getCustomTrucks() {
            if try !same(Py.map(r).get("key"), key) {
                rows.add(r)
            }
        }
        try writeJson(resolve(dataDir(), "trucks.json"), rows)
        return try getCustomTrucks()
    }

    // ---------------------------------------------------------------------------- projects

    /** The file is not a usable WarehouseCube project. The message is for the user. */
    public class ProjectError: IllegalArgumentException {
    }

    /** A project brought into the current shape, and the notices for the user. */
    public final class Cleaned {
        public let project: PyDict
        public let notices: JList<String>

        public init(_ project: PyDict, _ notices: JList<String>) {
            self.project = project
            self.notices = notices
        }
    }

    /** An entry of a record, which must be there. */
    private static func item(_ record: Any?, _ key: String) throws -> Any? {
        let k = AnyHashable(key)
        guard let m = jValue(record) as? AnyJMap, m.anyHas(k) else {
            throw Values.Refused("'" + key + "' is missing")
        }
        return m.anyGet(k)
    }

    private static func size(_ v: Any?) throws -> Int {
        let x: Any? = jValue(v)
        if let l = x as? AnyJList {
            return l.anyCount
        }
        if let m = x as? AnyJMap {
            return m.anyCount
        }
        if let s = x as? String {
            return s.unicodeScalars.count
        }
        throw Values.Refused("a list was expected, not " + Values.repr(v))
    }

    private static func lineInRange(_ row: Any?, _ lines: Any?) throws -> Bool {
        let n: Any = try Values.toInt(item(row, "line"))
        if try !Values.le(0, n) {
            return false
        }
        return try Values.lt(n, size(lines))
    }

    /** Is this stored plan complete enough to be looked at: placements with numbers that refer to its own lines? */
    static func planOk(_ plan: Any?) throws -> Bool {
        do {
            if !isMap(plan) {
                return false
            }
            let placements: Any? = try item(plan, "placements")
            if !isList(placements) {
                return false
            }
            let p: PyDict = try Py.map(plan)
            let lines: Any? = try item(p, "lines")
            for row in try Py.list(placements) {
                if try !lineInRange(row, lines) {
                    return false
                }
                for k in JList<String>.of("x", "y", "z", "l", "w", "h") {
                    _ = try Values.toFloat(item(row, k))
                }
            }
            if p.containsKey("unplaced") {
                let unplaced: Any? = p.get("unplaced")
                if !(isList(unplaced) || isMap(unplaced) || unplaced is String) {
                    return false
                }
                for u in try each(unplaced) {
                    if try !lineInRange(u, lines) {
                        return false
                    }
                }
            }
            let summary: Any? = try item(p, "summary")
            if !isMap(summary) {
                return false
            }
            return isMap(try item(p, "truck"))
        } catch is Values.Refused {
            return false
        }
    }

    public static func cleanProject(_ raw: Any?) throws -> Cleaned {
        return try cleanProject(raw, true)
    }

    /**
     * A project brought into the current shape, and notices for the user.
     *
     * Structure is validated strictly (a file that is not a project is refused). Stored
     * plans are not trusted: each is re-checked from its coordinates, so a plan that was
     * edited outside the application cannot be shown as valid.
     */
    public static func cleanProject(_ rawDocument: Any?, _ recheck: Bool) throws -> Cleaned {
        let notices = JList<String>()
        var ours: Bool = false
        if isMap(rawDocument) {
            if let format = try Py.map(rawDocument).get("format") as? String {
                ours = format == PROJECT_FORMAT
            }
        }
        if !ours {
            throw ProjectError("This is not a WarehouseCube project file.")
        }
        let raw: PyDict = try Py.map(rawDocument)
        let version: Any? = raw.get("version")
        var numbered: Bool = Values.isWholeType(version)
        if numbered {
            numbered = try !Values.lt(version, 1)
        }
        if !numbered {
            throw ProjectError("This project file has no valid version number.")
        }
        if try Values.gt(version, PROJECT_VERSION) {
            throw ProjectError("This project was saved by a newer version of WarehouseCubeApp (file version "
                    + Values.str(version) + "). Update the application to open it.")
        }
        for key in JList<String>.of("trucks", "lines") {
            if !isList(raw.get(key)) {
                throw ProjectError("The project file is damaged: '" + key + "' is missing.")
            }
        }
        let trucks = PyList()
        let lines = PyList()
        let settings: PyDict
        do {
            for t in try Py.list(raw.get("trucks")) {
                if isMap(t) {
                    trucks.add(try Planner.normalizeTruck(Py.map(t)))
                }
            }
            for line in try Py.list(raw.get("lines")) {
                if isMap(line) {
                    lines.add(try Planner.normalizeLine(Py.map(line)))
                }
            }
            let given: PyDict = try isMap(raw.get("settings")) ? Py.map(raw.get("settings")) : PyDict()
            settings = try Planner.normalizeSettings(given)
        } catch let e as Planner.PlanError {
            throw ProjectError("The project file is damaged: " + jStr(e.getMessage()))
        }
        let truckCount: Int = try Py.list(raw.get("trucks")).size()
        let lineCount: Int = try Py.list(raw.get("lines")).size()
        if trucks.size() != truckCount || lines.size() != lineCount {
            throw ProjectError("The project file is damaged: it contains entries that are not trucks or freight.")
        }
        // PORT: Swift takes two spellings of an accented letter for the same text, Java does not. Two
        // identifiers that differ in nothing else are the same one here (and in every map by
        // identifier of the port), so such trucks get new identifiers and such lines are refused.
        let seen = JSet<String>()
        for i in 0..<trucks.size() {
            let t: PyDict = try Py.map(trucks.get(i))
            var fresh: Bool = !Py.truthy(t.get("id"))
            if !fresh {
                fresh = seen.contains(try Py.s(t.get("id")))
            }
            if fresh {
                t.put("id", "t-" + randomHex().jSubstring(0, 8))
            }
            seen.add(try Py.s(t.get("id")))
            if !Py.truthy(t.get("name")) {
                t.put("name", "Truck " + String(i + 1))
            }
        }
        let known = JSet<String>()
        for line in lines {
            known.add(try Py.s(Py.map(line).get("id")))
        }
        if known.size() != lines.size() {
            throw ProjectError("The project file is damaged: two freight records share an identifier.")
        }
        let units: PyDict = try isMap(raw.get("units")) ? Py.map(raw.get("units")) : PyDict()
        let plans = PyList()
        var dropped: Int = 0
        var invalid: Int = 0
        let storedPlans: PyList = try Py.truthy(raw.get("plans")) ? each(raw.get("plans")) : PyList()
        for stored in storedPlans {
            if try !planOk(stored) {
                dropped += 1
                continue
            }
            if recheck {
                let plan: PyDict = try Py.map(stored)
                do {
                    let edited: Bool = Py.truthy(plan.get("edited"))
                    let fresh: PyDict = try Planner.checkPlan(plan)
                    fresh.put("edited", edited)
                    fresh.put("notes", isList(plan.get("notes")) ? plan.get("notes") : fresh.get("notes"))
                    let old: PyDict = try Py.map(plan.get("summary"))
                    let summary: PyDict = try Py.map(fresh.get("summary"))
                    for key in JList<String>.of("runtime_s", "strategy", "variants_run", "variants_total") {
                        if old.containsKey(key) {
                            summary.put(key, old.get(key))
                        }
                    }
                    let valid: Bool = Py.truthy(fresh.get("valid"))
                    if valid && !edited && old.get("result_statement") is String {
                        summary.put("result_statement", old.get("result_statement"))
                    }
                    invalid += valid ? 0 : 1
                    plans.add(fresh)
                } catch let e as Planner.NotARecord {
                    throw e                                  // not a plan at all: a fault, not a plan to leave out
                } catch let e as JException where e is IllegalArgumentException || e is Values.Refused
                        || e is ClassCastException || e is NoSuchElementException {
                    dropped += 1                             // a value of the wrong kind, or one that is missing
                }
            } else {
                plans.add(stored)
            }
        }
        if dropped != 0 {
            let were: String = dropped != 1 ? "s were" : " was"
            notices.add(String(dropped) + " stored loading plan" + were + " unreadable and "
                    + "left out. Optimize again to make a new plan.")
        }
        if invalid != 0 {
            let does: String = invalid != 1 ? "s do" : " does"
            let are: String = invalid != 1 ? "are" : "is"
            notices.add(String(invalid) + " stored loading plan" + does + " not pass the checks "
                    + "and " + are + " marked invalid.")
        }
        let remaining = PyList()
        let storedRemaining: PyList = try Py.truthy(raw.get("remaining")) ? each(raw.get("remaining")) : PyList()
        for entry in storedRemaining {
            if !isMap(entry) {
                continue
            }
            let r: PyDict = try Py.map(entry)
            if try !among(r.get("line_id"), known) {
                continue
            }
            do {
                let count: Any = try Values.toInt(item(r, "count"))
                let reason: Any? = r.get("reason")
                let otherwise: String = Py.truthy(r.get("reason_text")) ? Values.str(r.get("reason_text")) : ""
                if isList(reason) || isMap(reason) {
                    continue                                 // a reason that cannot be looked up
                }
                var text: String = otherwise
                if let code = reason as? String, let words = Planner.UNPLACED_REASONS.get(code) {
                    text = words
                }
                let shown: String = Py.truthy(reason) ? Values.str(reason) : ""
                remaining.add(Py.dict("line_id", r.get("line_id"), "count", count, "reason", shown, "reason_text", text))
            } catch is Values.Refused {
                // an entry without a usable count is left out
            }
        }
        let info: Any? = isMap(raw.get("import_info")) ? raw.get("import_info") : nil
        var active: Any? = raw.get("active_truck_id")
        if try !among(active, seen) {
            active = try trucks.isEmpty() ? nil : Py.map(trucks.get(0)).get("id")
        }
        let name: String = Py.truthy(raw.get("name")) ? Values.str(raw.get("name")) : "Untitled load"
        let project: PyDict = Py.dict(
                "format", PROJECT_FORMAT, "version", PROJECT_VERSION,
                "name", first(name, 200),
                "units", cleanUnits(units),
                "trucks", trucks,
                "active_truck_id", active,
                "lines", lines, "settings", settings, "plans", plans, "remaining", remaining, "import_info", info)
        // ---- packing status, pallets, consolidations and the pallet loading plan (file version 2).
        // A version 1 file has none of it: its freight starts as not packed, with no pallets.
        for key in JList<String>.of("pallets", "pallet_settings", "consolidations", "load") {
            project.put(key, raw.get(key))
        }
        notices.addAll(try Warehouse.normalize(project))
        if recheck {
            guard let estimates = palletEstimates, let check = loadPlanCheck else {
                throw IllegalStateException("Storage.wire has not been called: a project cannot be re-checked "
                        + "without the pallet estimates and the pallet loading plan check.")
            }
            try estimates(project)
            for key in JList<String>.of("plan", "pending") {
                let record: Any? = try Py.map(project.get("load")).get(key)
                if !Py.truthy(record) {
                    continue
                }
                if try !check(Py.map(record)) {
                    notices.add("The stored pallet loading plan does not pass the checks and is marked invalid.")
                }
            }
            let problems: JList<String> = try Warehouse.account(project)
            if !problems.isEmpty() {
                notices.add("The pallet records of this file do not add up: " + problems.get(0))
            }
        }
        return Cleaned(project, notices)
    }

    /**
     * The bytes of a project file: the project in the current shape with the versions of the
     * application and the engine and the time of saving, as compact JSON.
     */
    public static func projectBytes(_ project: PyDict) throws -> [UInt8] {
        let merged = PyDict(project)
        merged.put("format", PROJECT_FORMAT)
        merged.put("version", PROJECT_VERSION)
        let clean: PyDict = try cleanProject(merged, false).project
        clean.put("app_version", APP_VERSION)
        clean.put("engine_version", Engine.ENGINE_VERSION)
        clean.put("saved_at", now())
        return jUtf8(try Json.dumps(clean, Json.style().compact().noNan()))
    }

    /** Opens the bytes of a project file (UTF-8, with or without a byte order mark). */
    public static func loadProjectBytes(_ data: [UInt8]) throws -> Cleaned {
        if data.count > MAX_PROJECT_BYTES {
            throw ProjectError("The project file is too large.")
        }
        let raw: Any?
        do {
            let mark: Bool = data.count >= 3 && data[0] == 0xef && data[1] == 0xbb && data[2] == 0xbf
            raw = try parse(decode(data, mark ? 3 : 0))
        } catch let e as JException where e is CharacterCodingException || e is Json.JsonError {
            throw ProjectError("This is not a WarehouseCube project file, or it is damaged.")
        }
        return try cleanProject(raw)
    }
}
