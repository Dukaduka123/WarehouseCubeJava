import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * What the tests of the `Api` replace in the program, and how it is put back after each test.
 */
// PORT: not in the Java, where every test class leaves its data folder and its clock behind.
enum ApiFixture {
    private static var environment: ((String) -> String?)? = nil
    private static var clock: (() throws -> JLocalDateTime)? = nil

    /** Before each test: remembers what a test may replace. */
    static func remember() {
        environment = Storage.environment
        clock = Exports.clock
    }

    /** After each test. */
    static func restore() {
        if let e = environment {
            Storage.environment = e
        }
        if let c = clock {
            Exports.clock = c
        }
    }

    /** A backend without a window and without an output folder, on a data folder of its own. */
    static func api() throws -> Api {
        try Storage.useDataDir(StorageFixture.tempDir() + "/data")
        let made = Api(false, nil)
        Api.wire()
        return made
    }

    static func call(_ api: Api, _ method: String, _ params: PyDict) throws -> PyDict {
        let sent: String = try Json.dumps(params)
        return try Py.map(Json.loads(api.call(method, sent)))
    }
}
