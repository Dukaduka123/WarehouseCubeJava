import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The presets, the constants, where the data folder is, and how files are written. */
final class StorageFilesTest: XCTestCase {

    private var temp: String = ""

    override func setUpWithError() throws {
        try super.setUpWithError()
        temp = try StorageFixture.tempDir()
        StorageFixture.dataFolder(temp + "/data")
        StorageFixture.restart()
        StorageFixture.plain()
    }

    override func tearDown() {
        StorageFixture.restore()
        StorageFixture.deleteTree(temp)
        super.tearDown()
    }

    // PORT: helper. JUnit's `assertThrows`: what was thrown, nil (and a failure) when nothing was.
    private func thrown(_ body: () throws -> Void) throws -> JException? {
        do {
            try body()
        } catch let e as JException {
            return e
        }
        XCTFail("nothing was thrown")
        return nil
    }

    func testPresetsAndConstantsAreThoseOfTheReference() throws {
        let golden: PyDict = try Py.map(StorageFixture.json("presets.json"))
        Golden.assertSame(golden.get("presets"), try Storage.presets(), 0.0)
        let c: PyDict = try Py.map(golden.get("constants"))
        assertEquals(c.get("PROJECT_FORMAT"), Storage.PROJECT_FORMAT)
        assertEquals(c.get("PROJECT_VERSION"), Storage.PROJECT_VERSION)
        assertEquals(c.get("PROJECT_EXTENSION"), Storage.PROJECT_EXTENSION)
        assertEquals(c.get("MAX_PROJECT_BYTES"), Storage.MAX_PROJECT_BYTES)
        assertEquals(c.get("MAX_RECENT"), Storage.MAX_RECENT)
        Golden.assertSame(c.get("DEFAULT_PREFS"), Storage.DEFAULT_PREFS, 0.0)
        Golden.assertSame(c.get("DEFAULT_PREFS"), Storage.defaultPrefs(), 0.0)
        assertEquals(c.get("LENGTH_UNITS"), Storage.LENGTH_UNITS)
        assertEquals(c.get("WEIGHT_UNITS"), Storage.WEIGHT_UNITS)
        assertEquals(c.get("PRESET_ORDER"), Storage.PRESET_ORDER)
        assertEquals(c.get("app_version"), Storage.APP_VERSION)
        assertEquals(c.get("engine_version"), Engine.ENGINE_VERSION)
    }

    func testPresetsCoverTheRequiredEquipment() throws {
        let presets = JMap<String, PyDict>()
        for p in try Py.maps(Storage.presets()) {
            presets.put(try Py.s(p.get("key")), p)
        }
        for key in JList<String>.of("dry_van_53", "dry_van_48", "pup_28", "straight_truck_26", "reefer_53") {
            let preset: PyDict = try jNeed(presets.get(key))
            let t = PyDict(try Py.map(preset.get("truck")))
            assertEquals(false, t.get("verified"))
            t.put("id", "x")
            assertEquals(PyList(), try Planner.truckProblems(Planner.normalizeTruck(t)))
        }
        let van: PyDict = try jNeed(presets.get("dry_van_53"))
        let length: Double = try Py.f(Py.map(van.get("truck")).get("length_cm"))
        XCTAssertEqual(630.0 * 2.54, length, accuracy: 1e-9)
    }

    func testDataFolderIsTheOverrideWhenThereIsOne() throws {
        let wanted: String = temp + "/deep/override"
        let appData: String = temp + "/appdata"
        Storage.environment = { (name: String) -> String? in
            switch name {
            case "WAREHOUSECUBE_DATA_DIR":
                return wanted
            case "APPDATA":
                return appData
            default:
                return nil
            }
        }
        XCTAssertEqual(wanted, try Storage.dataDir())
        XCTAssertTrue(StorageFixture.isFolder(wanted))
        XCTAssertFalse(StorageFixture.isThere(appData))
    }

    func testDataFolderIsUnderTheApplicationDataFolder() throws {
        let appData: String = temp + "/appdata"
        Storage.environment = { (name: String) -> String? in
            switch name {
            case "WAREHOUSECUBE_DATA_DIR":
                return ""                                    // set but empty counts as not set
            case "APPDATA":
                return appData
            default:
                return nil
            }
        }
        let wanted: String = appData + "/WarehouseCubeApp"
        XCTAssertEqual(wanted, try Storage.dataDir())
        XCTAssertTrue(StorageFixture.isFolder(wanted))
        XCTAssertEqual(wanted, try Storage.dataDir())        // and again, now that it exists
    }

    func testDataFolderWithoutAnApplicationDataFolderIsUnderTheHomeFolder() throws {
        let home: String = temp + "/home"
        Storage.environment = { (name: String) -> String? in
            return name == "HOME" ? home : nil
        }
        let wanted: String = home + "/.config/WarehouseCubeApp"
        XCTAssertEqual(wanted, try Storage.dataDir())
        XCTAssertTrue(StorageFixture.isFolder(wanted))
    }

    func testWritingReplacesTheWholeFileAndLeavesNothingBehind() throws {
        let folder: String = temp + "/new/folders"
        let target: String = folder + "/file.bin"
        let first: [UInt8] = jUtf8("first content, the longer one")
        try Storage.writeAtomic(target, first)
        XCTAssertEqual(first, try jReadBytes(target))
        let second: [UInt8] = [0, 1, 2, 0xff]
        try Storage.writeAtomic(target, second)
        XCTAssertEqual(second, try jReadBytes(target))
        try Storage.writeAtomic(target, [])
        XCTAssertEqual(0, try jReadBytes(target).count)
        assertEquals(JList<String>.of("file.bin"), try StorageFixture.namesIn(folder))
    }

    func testWritingThatFailsLeavesTheOldFileAndNoTemporaryFile() throws {
        let folder: String = temp + "/occupied"
        let target: String = folder + "/target"
        let inside: String = target + "/inside.txt"
        try StorageFixture.createFolders(target)             // a folder where the file should go
        try jWriteBytes(inside, jUtf8("kept"))
        let e: JException? = try thrown { try Storage.writeAtomic(target, [1]) }
        XCTAssertTrue(e is IOException)
        assertEquals(JList<String>.of("target"), try StorageFixture.namesIn(folder))
        XCTAssertEqual(jUtf8("kept"), try jReadBytes(inside))
    }

    func testStoredDocumentsAreIndentedByOneBlank() throws {
        let file: String = temp + "/doc.json"
        let list: PyList = Py.listOf(1, 2.5, nil, true)
        try Storage.writeJson(file, Py.dict("a", list, "b", PyDict(), "c", "\u{e9}"))
        let wanted: String = "{\n \"a\": [\n  1,\n  2.5,\n  null,\n  true\n ],\n \"b\": {},\n \"c\": \"\\u00e9\"\n}"
        XCTAssertEqual(wanted, String(decoding: try jReadBytes(file), as: UTF8.self))
        assertEquals(Py.dict("a", 1), try Storage.readJson(temp + "/nothing.json", Py.dict("a", 1)))
        try jWriteBytes(file, [0xff])
        assertEquals("otherwise", try Storage.readJson(file, "otherwise"))
    }

    func testAFileLargerThanTheLimitIsRefusedBeforeItIsRead() throws {
        let data = [UInt8](repeating: 0, count: Storage.MAX_PROJECT_BYTES + 1)
        let e: JException? = try thrown { _ = try Storage.loadProjectBytes(data) }
        XCTAssertTrue(e is Storage.ProjectError)
        assertEquals("The project file is too large.", e?.getMessage())
        let atTheLimit = [UInt8](repeating: 0, count: 16)    // not too large: refused for what it is
        let other: JException? = try thrown { _ = try Storage.loadProjectBytes(atTheLimit) }
        XCTAssertTrue(other is Storage.ProjectError)
        assertEquals("This is not a WarehouseCube project file, or it is damaged.", other?.getMessage())
    }

    // PORT: not in the Java, whose reader ends such a file with a StackOverflowError: see `MAX_DEPTH`.
    func testAFileNestedTooDeeplyIsRefused() throws {
        let data: [UInt8] = jUtf8("[".jRepeat(200000))
        let e: JException? = try thrown { _ = try Storage.loadProjectBytes(data) }
        assertEquals("This is not a WarehouseCube project file, or it is damaged.", e?.getMessage())
    }

    func testAProjectCannotBeReCheckedBeforeTheSurroundingsAreConnected() throws {
        Storage.wire(nil, nil)
        let raw: PyDict = Py.dict("format", Storage.PROJECT_FORMAT, "version", 2, "trucks", PyList(), "lines", PyList())
        let e: JException? = try thrown { _ = try Storage.cleanProject(raw) }
        XCTAssertTrue(e is IllegalStateException)
        assertEquals(JList<String>(), try Storage.cleanProject(raw, false).notices)       // saving needs neither
        XCTAssertTrue(try Storage.projectBytes(raw).count > 0)
    }

    func testSavedAtIsTheTimeInUtcToTheSecond() throws {
        // 2027-03-04T05:06:07.987654Z
        Storage.clock = { Date(timeIntervalSince1970: 1804136767.987654) }
        let raw: PyDict = Py.dict("trucks", PyList(), "lines", PyList(), "name", "Clock")
        let text = String(decoding: try Storage.projectBytes(raw), as: UTF8.self)
        let saved: PyDict = try Py.map(Json.loads(text))
        assertEquals("2027-03-04T05:06:07+00:00", saved.get("saved_at"))
        assertEquals(Storage.APP_VERSION, saved.get("app_version"))
        assertEquals(Engine.ENGINE_VERSION, saved.get("engine_version"))
        let keys = JList<String>(saved.keySet())
        XCTAssertTrue(keys.size() > 6)
        assertEquals(JList<String>.of("app_version", "engine_version", "saved_at"), keys.subList(keys.size() - 3, keys.size()))
        assertEquals(JList<String>.of("format", "version", "name"), keys.subList(0, 3))
    }

    // PORT: Java first sets a source of identifiers that throws and replaces it before it is used;
    // that has no effect and is left out.
    func testNewIdentifiersAreEightRandomHexadecimalDigits() throws {
        Storage.clock = { Date() }
        StorageFixture.dataFolder(temp + "/data")
        let truck: PyDict = Py.dict("length_cm", 800.0, "width_cm", 240.0, "height_cm", 240.0)
        Storage.randomHex = { jRandomHex() }
        _ = try Storage.saveCustomTruck("One", truck, nil)
        let rows: JList<PyDict> = try Py.maps(Storage.saveCustomTruck("Two", truck, nil))
        XCTAssertEqual(2, rows.size())
        for r in rows {
            let key: String = try Py.s(r.get("key"))
            XCTAssertTrue(key.jMatches("c-[0-9a-f]{8}"), key)
        }
        let one: String = try Py.s(rows.getChecked(0).get("key"))
        let two: String = try Py.s(rows.getChecked(1).get("key"))
        XCTAssertNotEqual(one, two)
        let recent: JList<PyDict> = try Py.maps(Storage.addRecent(temp + "/x.warehousecube", "X"))
        let at: String = try Py.s(recent.getChecked(0).get("saved_at"))
        XCTAssertTrue(at.jMatches("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\+00:00"), at)
    }

    func testNamesOfRecentFilesComeFromTheLastPartOfThePath() {
        XCTAssertEqual("archive.tar", Storage.stem("C:/nowhere/dir.d/archive.tar.gz"))
        XCTAssertEqual(".hidden", Storage.stem(".hidden"))
        XCTAssertEqual("trailing.", Storage.stem("folder/trailing."))
        XCTAssertEqual("folder", Storage.stem("some/folder/"))
        XCTAssertEqual("plain", Storage.stem("plain"))
        XCTAssertEqual("", Storage.stem(""))
    }
}
