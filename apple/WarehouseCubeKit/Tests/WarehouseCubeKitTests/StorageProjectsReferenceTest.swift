import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Real project files (made through the application's interface, edited outside it, and the
 * sample files): opening one gives the recorded project and notices, exactly, and saving what
 * was opened gives the recorded bytes.
 */
final class StorageProjectsReferenceTest: XCTestCase {

    private var temp: String = ""

    override func setUpWithError() throws {
        try super.setUpWithError()
        temp = try StorageFixture.tempDir()
        StorageFixture.dataFolder(temp + "/data")
        StorageFixture.restart()
    }

    override func tearDown() {
        // opening and saving project bytes touches nothing in the data folder
        XCTAssertFalse(StorageFixture.isThere(temp + "/data"))
        StorageFixture.restore()
        StorageFixture.deleteTree(temp)
        super.tearDown()
    }

    private func cases(_ mode: String) throws {
        var n: Int = 0
        for entry in try Py.maps(StorageFixture.json("projects/index.json")) {
            n += 1
            let own: Bool = mode == "full" && !Py.b(entry.get("full_same"))
            let recorded: String = try Py.s(own ? entry.get("full") : entry.get("plain"))
            let saved: String? = try Py.sN(own ? entry.get("full_saved") : entry.get("plain_saved"))
            let name: String = jStr(entry.get("name")) + " (" + mode + ")"
            do {
                let file: String = try Py.s(entry.get("file"))
                let data: [UInt8] = try StorageFixture.resource("projects/" + file)
                let expected: Any? = try StorageFixture.json("projects/" + recorded)
                let actual: Any? = try StorageFixture.outcome { try StorageFixture.opened(data) }
                try PackerReferenceTest.assertSameOrThrow(expected, actual, 0.0)
                if let savedFile = saved {
                    let copy: Any? = Py.deepCopy(try Py.map(actual).get("project"))
                    StorageFixture.restart()
                    let bytes: [UInt8] = try Storage.projectBytes(Py.map(copy))
                    let wanted: [UInt8] = try StorageFixture.resource("projects/" + savedFile)
                    if let d = StorageFixture.difference(wanted, bytes) {
                        XCTFail(name + ": " + d)
                    }
                }
            } catch let e as JException {
                XCTFail(name + ": " + e.description)
            }
        }
        XCTAssertTrue(n > 0)
    }

    /** With stand-ins for the pallet estimates and the pallet loading plan check: the result depends on this class alone. */
    func testPlain() throws {
        StorageFixture.plain()
        try cases("plain")
    }

    /** With the real pallet estimates and pallet loading plan check. */
    func testFull() throws {
        StorageFixture.full()
        try cases("full")
    }
}
