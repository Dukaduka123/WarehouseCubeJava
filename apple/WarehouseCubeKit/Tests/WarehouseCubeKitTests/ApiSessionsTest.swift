import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The recorded sessions of the reference application, replayed call by call: every method with
 * usable and unusable input, the optimization in every mode, several trucks, saving and opening
 * projects, the reports, the pallet workflow and the file dialogs of the desktop.
 *
 * Every optimization in the sessions has a time limit far above what it needs, so the
 * searches end by themselves and give the same plan in both programs.
 */
final class ApiSessionsTest: XCTestCase {
    override func setUp() {
        super.setUp()
        ApiFixture.remember()
    }

    override func tearDown() {
        ApiFixture.restore()
        super.tearDown()
    }

    /** Where the words behind an unexplained fault differ from the reference's, they are listed in the log. */
    override class func tearDown() {
        print("app-fault-wordings: " + String(ApiReplay.wordings.size()))
        for w in ApiReplay.wordings {
            print("  " + ApiReplay.brief(w))
        }
        super.tearDown()
    }

    private func session(_ name: String) throws {
        try ApiReplay(name).run()
    }

    func testBasics() throws {
        try session("basics")
    }

    func testNowhere() throws {
        try session("nowhere")
    }

    func testFreight() throws {
        try session("freight")
    }

    func testImport() throws {
        try session("import")
    }

    func testOptimize() throws {
        try session("optimize")
    }

    func testMulti() throws {
        try session("multi")
    }

    func testProject() throws {
        try session("project")
    }

    func testDesktop() throws {
        try session("desktop")
    }

    func testPallets() throws {
        try session("pallets")
    }

    func testManifest() throws {
        try session("manifest")
    }

    func testCancel() throws {
        try session("cancel")
    }

    // PORT: not in the Java: what is not a part of the app says so.
    func testMethodsThatAreNotPartOfTheApp() throws {
        let api: Api = try ApiFixture.api()
        for method in Api.NOT_ON_THIS_DEVICE {
            let answer: PyDict = try ApiFixture.call(api, method, PyDict())
            let expected: PyDict = Py.dict("ok", false, "error", "This is not part of the app on this device.")
            assertEquals(expected, answer, method)
        }
    }

    // PORT: not in the Java, which catches a stack overflow here.
    func testARequestNestedTooDeeplyIsAnError() throws {
        let api: Api = try ApiFixture.api()
        let n: Int = 100_000
        let answer: String = api.call("set_dirty", "[".jRepeat(n) + "]".jRepeat(n))
        XCTAssertEqual(answer, "{\"ok\": false, \"error\": \"Something went wrong inside the application: StackOverflowError\"}")
        XCTAssertFalse(api.dirty())
    }
}
