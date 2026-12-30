import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Sequences of preference, recent-list and saved-truck operations: after every step the answer
 * and the bytes of `prefs.json` and `trucks.json` are those of the reference. Each
 * sequence runs in a data folder of its own. The paths in the reference are those of Windows.
 */
// PORT: the Java test runs on Windows only. Here the paths of the reference are written the way of
// this system first (see `opHere`, `here` and `bytesHere`), and the sequences run on that. Left out
// are only the steps after a `prefs.json` with drives and shares in it (the last four steps of
// "preferences file damaged"): what they expect is how Windows reads such paths.
final class StorageFolderReferenceTest: XCTestCase {

    private static let ROOT: String = "<ROOT>"
    private static let FILES: String = "<FILES>"

    override func tearDown() {
        StorageFixture.restore()
        super.tearDown()
    }

    func testSequences() throws {
        var n: Int = 0
        for sequence in try Py.maps(StorageFixture.json("folder.json")) {
            n += 1
            do {
                try StorageFolderReferenceTest.runSteps(Py.maps(sequence.get("steps")))
            } catch let e as JException {
                XCTFail(jStr(sequence.get("name")) + ": " + e.description)
            }
        }
        XCTAssertTrue(n > 0)
    }

    /** The value with every text in it changed by `change`. */
    private static func texts(_ v: Any?, _ change: (String) -> String) throws -> Any? {
        let x: Any? = jValue(v)
        if let s = x as? String {
            return change(s)
        }
        if x is AnyJList {
            let out = PyList()
            for item in try Py.list(x) {
                out.add(try texts(item, change))
            }
            return out
        }
        if x is AnyJMap {
            let out = PyDict()
            for e in try Py.map(x).entrySet() {
                out.put(e.key, try texts(e.value, change))
            }
            return out
        }
        return x
    }

    private static func replace(_ v: Any?, _ from: String, _ to: String) throws -> Any? {
        return try texts(v) { (s: String) -> String in
            return s.jReplace(from, to)
        }
    }

    // PORT: helper. A recorded answer with its paths in the form of this system.
    private static func here(_ v: Any?) throws -> Any? {
        return try texts(v) { (s: String) -> String in
            return s.jContains(ROOT) ? s.jReplace("\\", "/") : s
        }
    }

    // PORT: helper. An operation with its path in the form of this system. Where the reference uses
    // that Windows does not tell capitals from small letters, the name as it is on the disk; where
    // it removes a path in another spelling (which must not be found), another spelling of here.
    private static func opHere(_ op: PyList) throws -> PyList {
        let out = PyList(op)
        let kind: String = try Py.s(op.getChecked(0))
        let withPath: JList<String> = JList<String>.of("touch", "delete", "add_recent", "remove_recent")
        if withPath.contains(kind) {
            var path: String = try Py.s(op.getChecked(1))
            if kind == "remove_recent" && path.jContains(ROOT + "/") {
                path = path.jReplace(ROOT + "/", ROOT + "//")
            } else {
                path = path.jReplace("\\", "/")
                path = path.jReplace("/FILES/A.WAREHOUSECUBE", "/files/a.warehousecube")
                path = path.jReplace("/SUB FOLDER/", "/Sub Folder/")
            }
            out.set(1, path)
        }
        return out
    }

    // PORT: helpers. Bytes as Latin-1 text and back, so that nothing is changed by the replacement.
    private static func latin(_ bytes: [UInt8]) -> String {
        return String(bytes.map { (b: UInt8) -> UInt16 in UInt16(b) })
    }

    private static func bytes(_ latin: String) -> [UInt8] {
        return latin.utf16.map { (c: UInt16) -> UInt8 in UInt8(truncatingIfNeeded: c) }
    }

    // PORT: helper. The recorded bytes of a file with its paths in the form of this system: from the
    // mark of the folder to the end of the text, an escaped backslash is a slash.
    private static func bytesHere(_ recorded: [UInt8]) -> [UInt8] {
        let parts: JList<String> = latin(recorded).jSplit(ROOT, -1)
        var out: String = ""
        for i in 0..<parts.size() {
            let part: String = parts.get(i)
            if i == 0 {
                out = part
                continue
            }
            let quote: Int = part.jIndexOf("\"")
            let end: Int = quote < 0 ? part.jLength() : quote
            let path: String = part.jSubstring(0, end).jReplace("\\\\", "/")
            out += ROOT + path + part.jSubstring(end)
        }
        return bytes(out)
    }

    private static func escaped(_ path: String) throws -> String {
        let quoted: String = try Json.dumps(path)
        return quoted.jSubstring(1, quoted.jLength() - 1)
    }

    private static func fileShown(_ file: String, _ root: String) throws -> [UInt8]? {
        if !StorageFixture.isThere(file) {
            return nil
        }
        let text: String = latin(try jReadBytes(file))
        return bytes(text.jReplace(try escaped(root), ROOT))
    }

    private static func parentOf(_ path: String) -> String {
        let at: Int = path.jLastIndexOf("/")
        return path.jSubstring(0, at)
    }

    private static func runSteps(_ steps: JList<PyDict>) throws {
        let root: String = try StorageFixture.tempDir()
        defer {
            StorageFixture.deleteTree(root)
        }
        let data: String = root + "/data"
        let files: String = root + "/files"
        try StorageFixture.createFolders(files)
        try jWriteBytes(files + "/exists.warehousecube", jUtf8("{}"))
        StorageFixture.dataFolder(data)
        StorageFixture.plain()
        var n: Int = 0
        var pathsOfWindows: Bool = false
        for step in steps {
            n += 1
            let given: PyList = try Py.list(step.get("op"))
            let named: Any? = try replace(opHere(given), ROOT, root)
            let op: PyList = try Py.list(replace(named, FILES, files))
            let kind: String = try Py.s(op.getChecked(0))
            let at: String = "step " + String(n) + " " + (try Json.dumps(given))
            var result: Any? = nil
            switch kind {
            case "write":
                try StorageFixture.createFolders(data)
                let written: [UInt8] = try StorageFixture.b64(op.getChecked(2))
                let content: String = latin(written).jReplace(FILES, try escaped(files))
                pathsOfWindows = content.jContains("\"C:\\\\")
                let name: String = try Py.s(op.getChecked(1))
                try jWriteBytes(data + "/" + name, bytes(content))
            case "touch":
                let file: String = files + "/" + (try Py.s(op.getChecked(1)))
                try StorageFixture.createFolders(parentOf(file))
                try jWriteBytes(file, jUtf8("{}"))
            case "delete":
                let file: String = files + "/" + (try Py.s(op.getChecked(1)))
                do {
                    try FileManager.default.removeItem(atPath: file)
                } catch {
                    throw IOException(file, error)
                }
            default:
                if !pathsOfWindows {
                    result = try StorageFixture.outcome { try call(kind, op) }
                }
            }
            if pathsOfWindows {
                print("skipped, paths of Windows: " + at.jSubstring(0, Swift.min(120, at.jLength())))
                continue
            }
            let expected: Any? = try here(step.get("result"))
            let shown: Any? = try replace(result, root, ROOT)
            do {
                if StorageFixture.isCrash(expected) {
                    if !StorageFixture.isCrash(shown) {
                        throw AssertionError("expected a failure but was " + (try Json.dumps(shown)))
                    }
                } else {
                    try PackerReferenceTest.assertSameOrThrow(expected, shown, 0.0)
                }
                for name in JList<String>.of("prefs", "trucks") {
                    try sameFile(name + ".json", step.get(name + "_b64"), fileShown(data + "/" + name + ".json", root))
                }
                if StorageFixture.isThere(data) {
                    let left: JList<String> = try StorageFixture.namesIn(data)
                    left.removeIf { (x: String) -> Bool in
                        return x == "prefs.json" || x == "trucks.json"
                    }
                    try CoreCases.assertEqualsOrThrow(JList<String>(), left, "files left behind")
                }
            } catch let e as AssertionError {
                throw AssertionError(at + ": " + jStr(e.getMessage()), e)
            }
        }
    }

    private static func sameFile(_ name: String, _ recorded: Any?, _ found: [UInt8]?) throws {
        if jValue(recorded) == nil {
            try CoreCases.assertTrueOrThrow(found == nil, name + " exists")
            return
        }
        guard let bytes = found else {
            throw AssertionError(name + " does not exist")
        }
        let wanted: [UInt8] = bytesHere(try StorageFixture.b64(recorded))
        if let d = StorageFixture.difference(wanted, bytes) {
            throw AssertionError(name + ": " + d)
        }
    }

    // PORT: Java's `Py.map` of null is null (no preferences, no truck), so `Py.mapN`.
    private static func call(_ kind: String, _ op: PyList) throws -> Any? {
        switch kind {
        case "get_prefs":
            return try Storage.getPrefs()
        case "set_prefs":
            return try Storage.setPrefs(Py.mapN(op.getChecked(1)))
        case "get_recent":
            return try Storage.getRecent()
        case "add_recent":
            return try Storage.addRecent(Py.s(op.getChecked(1)), op.getChecked(2))
        case "remove_recent":
            return try Storage.removeRecent(Py.s(op.getChecked(1)))
        case "get_custom_trucks":
            return try Storage.getCustomTrucks()
        case "save_custom_truck":
            return try Storage.saveCustomTruck(op.getChecked(1), Py.mapN(op.getChecked(2)), op.getChecked(3))
        case "delete_custom_truck":
            return try Storage.deleteCustomTruck(op.getChecked(1))
        default:
            throw IllegalStateException(kind)
        }
    }
}
