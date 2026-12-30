import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * What the reference tests of `Storage` share: a data folder of their own, the fixed clock
 * and identifiers the reference results were recorded with, and the two ways of opening a project
 * ("plain", with fixed stand-ins for the pallet estimates and the pallet loading plan check, and
 * "full", with the real ones).
 */
enum StorageFixture {

    static let GOLDEN: String = "io/storage/"
    /** 2026-01-31T12:00:00Z in seconds since 1970. */
    private static let START: Double = 1769860800.0
    private static var ticks: Int = 0
    private static var ids: Int = 0

    /** The clock starts again at 2026-01-31T12:00:00+00:00 and the identifiers at 1. */
    static func restart() {
        ticks = 0
        ids = 0
        Storage.clock = { () -> Date in
            let n: Int = StorageFixture.ticks
            StorageFixture.ticks += 1
            return Date(timeIntervalSince1970: StorageFixture.START + Double(n))
        }
        Storage.randomHex = { () -> String in
            StorageFixture.ids += 1
            return jHex(StorageFixture.ids, 8) + "0".jRepeat(24)
        }
    }

    // PORT: helper. Everything the tests replace in `Storage` as it was: called after each test.
    static func restore() {
        Storage.clock = { Date() }
        Storage.randomHex = { jRandomHex() }
        Storage.environment = { (name: String) -> String? in
            return Storage.systemEnvironment(name)
        }
        Storage.wire(nil, nil)
    }

    /** Points the data folder at `folder` (which need not exist yet). */
    static func dataFolder(_ folder: String) {
        Storage.environment = { (name: String) -> String? in
            return name == "WAREHOUSECUBE_DATA_DIR" ? folder : nil
        }
    }

    /** Estimating pallet sizes does nothing; a stored pallet loading plan passes unless its record is marked. */
    static func plain() {
        Storage.wire({ (project: PyDict) throws -> Void in
        }, { (record: PyDict) throws -> Bool in
            return !jEquals("fail", record.get("test_recheck"))
        })
    }

    /** The real pallet estimates and pallet loading plan check. */
    // PORT: Java looks for the two by reflection, as they were written later. Here they are there.
    static func full() {
        Storage.wire({ (project: PyDict) throws -> Void in
            _ = try Palletize.refresh(project)
        }, { (record: PyDict) throws -> Bool in
            return try LoadPlan.recheck(record)
        })
    }

    /**
     * The result of a call as the reference records it: the value, or `{"error": ...}` for a
     * refused project, `{"plan_error": ...}` for a refused request, `{"crash": ...}` for
     * anything else that was thrown.
     */
    // PORT: a stack overflow, which Java catches here too, cannot be caught in Swift.
    static func outcome(_ call: () throws -> Any?) throws -> Any? {
        restart()
        do {
            return try call()
        } catch let e as Storage.ProjectError {
            return Py.dict("error", e.getMessage())
        } catch let e as Planner.PlanError {
            return Py.dict("plan_error", e.getMessage())
        } catch let e as JException {
            let kind: String = String(describing: type(of: e))
            return Py.dict("crash", kind, "message", e.getMessage() ?? "null")
        }
    }

    static func isCrash(_ recorded: Any?) -> Bool {
        if let m = jValue(recorded) as? PyDict {
            return m.containsKey("crash")
        }
        return false
    }

    private static func shown(_ c: Storage.Cleaned) -> PyDict {
        let out = PyDict()
        out.put("project", c.project)
        out.put("notes", c.notices)
        return out
    }

    static func opened(_ data: [UInt8]) throws -> PyDict {
        return shown(try Storage.loadProjectBytes(data))
    }

    static func cleaned(_ raw: Any?, _ recheck: Bool) throws -> PyDict {
        return shown(try Storage.cleanProject(raw, recheck))
    }

    static func resource(_ path: String) throws -> [UInt8] {
        return try jReadBytes(Golden.url(GOLDEN + path).path)
    }

    static func json(_ path: String) throws -> Any? {
        return try Json.loads(String(decoding: try resource(path), as: UTF8.self))
    }

    static func b64(_ text: Any?) throws -> [UInt8] {
        let given: String = try Py.s(text)
        guard let data = Data(base64Encoded: given) else {
            throw IllegalArgumentException("not Base64: " + given)
        }
        return [UInt8](data)
    }

    // PORT: helper. Java's `Base64.getEncoder().encodeToString(bytes)`.
    static func encoded(_ bytes: [UInt8]) -> String {
        return Data(bytes).base64EncodedString()
    }

    /** Where two byte sequences first differ, with the text around it, or nil when they are the same. */
    static func difference(_ expected: [UInt8], _ actual: [UInt8]) -> String? {
        let n: Int = Swift.min(expected.count, actual.count)
        var i: Int = 0
        while i < n && expected[i] == actual[i] {
            i += 1
        }
        if i == n && expected.count == actual.count {
            return nil
        }
        let sizes: String = "(expected " + String(expected.count) + " bytes, was " + String(actual.count) + ")"
        return "bytes differ at " + String(i) + " " + sizes + ": expected ..."
                + around(expected, i) + "... but was ..." + around(actual, i) + "..."
    }

    private static func around(_ data: [UInt8], _ at: Int) -> String {
        let from: Int = Swift.max(0, at - 60)
        let to: Int = Swift.min(data.count, at + 60)
        return String(decoding: data[from..<to], as: UTF8.self)
    }

    // PORT: helper. JUnit's `@TempDir`: a new, empty folder, under its real path.
    static func tempDir() throws -> String {
        let url: URL = FileManager.default.temporaryDirectory
                .appendingPathComponent("warehousecube-storage-" + UUID().uuidString)
        try createFolders(url.path)
        return Storage.resolved(url.path)
    }

    static func createFolders(_ path: String) throws {
        do {
            try FileManager.default.createDirectory(atPath: path, withIntermediateDirectories: true)
        } catch {
            throw UncheckedIOException(path, error)
        }
    }

    static func isThere(_ path: String) -> Bool {
        return FileManager.default.fileExists(atPath: path)
    }

    static func isFolder(_ path: String) -> Bool {
        var folder: ObjCBool = false
        return FileManager.default.fileExists(atPath: path, isDirectory: &folder) && folder.boolValue
    }

    /** The names of what is in a folder. */
    static func namesIn(_ path: String) throws -> JList<String> {
        do {
            let names: [String] = try FileManager.default.contentsOfDirectory(atPath: path)
            return JList<String>(names)
        } catch {
            throw UncheckedIOException(path, error)
        }
    }

    static func deleteTree(_ root: String) {
        // a temporary folder that stays behind does no harm
        try? FileManager.default.removeItem(atPath: root)
    }
}
