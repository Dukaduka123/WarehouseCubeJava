import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The half of the two-way check with the reference application that runs here (the other half is
 * `parity/check_io_storage_cross.py`, which says how to run both). In a work folder:
 *
 * - reads the data folder the reference application wrote (`pydata`) and writes down what it found;
 * - opens every project file the reference application saved (`pyproj`), writes down what it got and
 *   saves it again (`javaproj`);
 * - fills a data folder of its own (`javadata`) and writes down its answers.
 */
// PORT: in Java this is a program with `main(work folder)`, not a test. Here it is a test that is
// skipped unless the environment variable WAREHOUSECUBE_STORAGE_CROSS names the work folder:
//     WAREHOUSECUBE_STORAGE_CROSS=$WORK swift test --filter StorageCrossCheck
// The names of the files are those of the Java, which the other half reads.
final class StorageCrossCheck: XCTestCase {

    private static func write(_ folder: String, _ name: String, _ value: Any?) throws {
        try StorageFixture.createFolders(folder)
        try jWriteBytes(folder + "/" + name, jUtf8(try Json.dumps(value)))
    }

    private static func answers() throws -> PyDict {
        let out = PyDict()
        out.put("prefs", try Storage.getPrefs())
        out.put("recent", try Storage.getRecent())
        out.put("custom_trucks", try Storage.getCustomTrucks())
        return out
    }

    func testMain() throws {
        let env: [String: String] = ProcessInfo.processInfo.environment
        guard let given = env["WAREHOUSECUBE_STORAGE_CROSS"], !given.isEmpty else {
            throw XCTSkip("a check with the reference application: set WAREHOUSECUBE_STORAGE_CROSS to the work folder")
        }
        defer {
            StorageFixture.restore()
        }
        let work: String = Storage.resolved(given)
        // stand-ins for the pallet estimates and the pallet loading plan check, as in the other half
        StorageFixture.plain()

        // ---- what the reference application left in its data folder
        StorageFixture.dataFolder(work + "/pydata")
        try StorageCrossCheck.write(work, "java_reads.json", StorageCrossCheck.answers())

        // ---- the project files the reference application saved
        let names: JList<String> = try StorageFixture.namesIn(work + "/pyproj")
        names.removeIf { (n: String) -> Bool in
            return !n.jEndsWith(Storage.PROJECT_EXTENSION)
        }
        names.sort { (a: String, b: String) -> Int in
            return jCompare(a, b)
        }
        try StorageFixture.createFolders(work + "/javaproj")
        for name in names {
            let opened: Storage.Cleaned = try Storage.loadProjectBytes(jReadBytes(work + "/pyproj/" + name))
            let shown: PyDict = Py.dict("project", opened.project, "notes", opened.notices)
            try StorageCrossCheck.write(work + "/java_opened", name + ".json", shown)
            try Storage.writeAtomic(work + "/javaproj/" + name, Storage.projectBytes(opened.project))
        }

        // ---- a data folder filled here
        let files: String = work + "/files"
        StorageFixture.dataFolder(work + "/javadata")
        let camera: PyList = Py.listOf(1, 2.5, nil)
        let viewer: PyDict = Py.dict("labels", true, "opacity", 0.35, "title", "Qu\u{e9}bec \u{1f69a}", "camera", camera)
        let units: PyDict = Py.dict("length", "cm", "weight", "kg")
        _ = try Storage.setPrefs(Py.dict("units", units, "theme", "dark", "bogus", 1, "viewer", viewer))
        _ = try Storage.setPrefs(Py.dict("viewer", Py.dict("grid", false)))
        for name in names {
            _ = try Storage.addRecent(work + "/javaproj/" + name, "Saved here: " + name)
        }
        _ = try Storage.addRecent(files + "/missing.warehousecube", "Missing \u{2013} \"quoted\"")
        _ = try Storage.addRecent(files + "/EXISTS.warehousecube", nil)
        _ = try Storage.removeRecent(work + "/javaproj/" + names.getChecked(0))
        let van: PyDict = Py.dict("id", "t-pup_28", "name", "x", "preset", nil, "verified", true, "length_cm", 833.12,
                "width_cm", 251.46, "height_cm", 269.24, "max_payload_kg", 10205.83, "door_width_cm", 238.76,
                "door_height_cm", 264.16)
        let wheelBox: PyDict = Py.dict("name", "Wheel box", "kind", "obstruction",
                "x_cm", 300, "y_cm", 0, "z_cm", 0, "length_cm", 90, "width_cm", 30, "height_cm", 25)
        let box: PyDict = Py.dict("length_cm", 792.48, "width_cm", 243.84, "height_cm", 243.84, "max_payload_kg", 4535.92,
                "note", "Liftgate", "axle_count", 2, "structures", Py.listOf(wheelBox))
        _ = try Storage.saveCustomTruck("Our reefer", van, nil)
        let saved: PyList = try Storage.saveCustomTruck("City box \u{fc}", box, nil)
        let key: Any? = try Py.map(saved.getChecked(1)).get("key")
        _ = try Storage.saveCustomTruck("Own key", van, "my-key")
        _ = try Storage.saveCustomTruck("City box, renamed", box, key)
        _ = try Storage.deleteCustomTruck("my-key")
        try StorageCrossCheck.write(work, "java_answers.json", StorageCrossCheck.answers())
        print("read pydata, opened and saved " + String(names.size()) + " projects, filled javadata")
    }
}
