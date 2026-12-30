import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The pallet workbook and the pages to print for pallets (labels with barcodes, loading steps,
 * transfer lists) against the recorded reference.
 */
final class ExportsPalletsTest: XCTestCase {

    override func setUp() {
        super.setUp()
        ExportsFixture.fixClock()
    }

    override func tearDown() {
        ExportsFixture.restore()
        super.tearDown()
    }

    /** Hands in the answers of the pallet loading module as they were recorded with a case. */
    static func wire(_ c: PyDict) throws {
        let results: PyDict = try Py.map(c.get("results"))
        Exports.wire { (project: PyDict) throws -> PyDict in
            if results.containsKey("value") {
                return try Py.copyMap(results.get("value"))
            }
            if results.containsKey("error") {
                throw IllegalArgumentException(try Py.sN(results.get("error")))
            }
            throw IllegalStateException(jStr(results.get("message")))
        }
    }

    /** The workbook, with the answers of the pallet loading module as they were recorded. */
    func testWorkbook() throws {
        try ExportsFixture.eachCase("pallets") { (name: String) throws -> Void in
            let c: PyDict = try ExportsFixture.loadMap("pallets/" + name + ".json.gz")
            try ExportsPalletsTest.wire(c)
            let recorded: PyDict = try Py.map(c.get("xlsx"))
            let actual: Any? = try ExportsFixture.outcome { () throws -> Any? in
                return try Exports.palletsXlsxBytes(ExportsFixture.project(c.get("project")), ExportsFixture.mapOrNull(c.get("units")))
            }
            if recorded.containsKey("sheets") {
                guard let data = ExportsFixture.bytes(actual) else {
                    throw AssertionError(name + ": " + ExportsFixture.brief(actual))
                }
                try PackerReferenceTest.assertSameOrThrow(recorded, ExportsFixture.describeWorkbook(data), 0.0)
            } else {
                try ExportsFixture.sameFailure(recorded, actual, name)
            }
        }
    }

    /** The answers of the pallet arranging module itself are the recorded ones. */
    func testStackCapacity() throws {
        try ExportsFixture.eachCase("pallets") { (name: String) throws -> Void in
            let c: PyDict = try ExportsFixture.loadMap("pallets/" + name + ".json.gz")
            let recorded: PyDict = try Py.map(c.get("stack_capacity"))
            if !recorded.containsKey("list") {
                return
            }
            let project: PyDict = try ExportsFixture.project(c.get("project"))
            let pallets: PyList = try Py.list(project.get("pallets"))
            let expected: PyList = try Py.list(recorded.get("list"))
            for i in 0..<pallets.size() {
                let capacity: PyDict = try Palletize.stackCapacity(project, Py.map(pallets.get(i)))
                try PackerReferenceTest.assertSameOrThrow(expected.getChecked(i), capacity, 0.0)
            }
        }
    }

    func testPagesToPrint() throws {
        try ExportsFixture.eachCase("pallets") { (name: String) throws -> Void in
            let c: PyDict = try ExportsFixture.loadMap("pallets/" + name + ".json.gz")
            var n = 0
            for o in try Py.list(c.get("pages")) {
                let page: PyDict = try Py.map(o)
                let which: String = jStr(page.get("what")) + " " + jStr(page.get("labels")) + " " + jStr(page.get("plan_id"))
                let what: String = name + " page " + String(n) + " " + which
                n += 1
                let actual: Any? = try ExportsFixture.outcome { () throws -> Any? in
                    return try Exports.palletsHtml(ExportsFixture.project(c.get("project")), Py.sN(page.get("what")),
                            ExportsFixture.mapOrNull(c.get("units")), page.get("labels"), page.get("plan_id"))
                }
                if page.containsKey("text") {
                    try CoreCases.assertEqualsOrThrow(page.get("text"), actual, what)
                } else if page.containsKey("error") {
                    try CoreCases.assertEqualsOrThrow(Py.dict("error", page.get("error")), actual, what)
                } else {
                    try CoreCases.assertTrueOrThrow(ExportsFixture.isCrash(actual),
                            what + ": the original breaks down, here: " + ExportsFixture.brief(actual))
                }
            }
            try CoreCases.assertTrueOrThrow(n >= 6, name)
        }
    }
}
