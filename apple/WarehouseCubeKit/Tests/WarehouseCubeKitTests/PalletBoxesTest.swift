import Foundation
import XCTest
@testable import WarehouseCubeKit

final class PalletBoxesTest: XCTestCase {
    private func apply(_ project: PyDict, _ action: PyDict) throws -> PyDict {
        return try Warehouse.apply(project, action, PalletizeCases.extra()).project
    }

    private func typed(_ name: String, _ count: String) -> PalletBoxes.Typed {
        var t = PalletBoxes.Typed()
        t.name = name
        t.length = "20"
        t.width = "16"
        t.height = "12"
        t.weight = "18"
        t.count = count
        return t
    }

    /** Two pallets and a freight list with one line of so many boxes. */
    private func start(_ boxes: Int) throws -> PyDict {
        var p: PyDict = try Project.newProject(PyDict(), Docs.of("length", "in", "weight", "lb"))
        let line: PyDict = try XCTUnwrap(try PalletBoxes.line(typed("Lamps", String(boxes)), "", "in", "lb"))
        p = try Warehouse.prepare(Docs.with(p, "lines", Docs.listOf(line)))
        for label in ["A", "B"] {
            p = try apply(p, try PalletsLogic.createAction(label))
        }
        return p
    }

    func testBoxesOfTheListAndOfAnotherPalletCanBePutOnANewOne() throws {
        var p: PyDict = try start(10)
        var all: [PalletBoxes.Source] = try PalletBoxes.sources(p, "A")
        XCTAssertEqual(["10 on no pallet"], all.map { $0.place })
        p = try apply(p, try XCTUnwrap(try PalletBoxes.action("A", all[0], "10", false)))
        XCTAssertEqual([], try PalletBoxes.sources(p, "A").map { $0.place })

        all = try PalletBoxes.sources(p, "B")
        XCTAssertEqual(["10 on A"], all.map { $0.place })
        XCTAssertEqual("Lamps", all[0].name)
        p = try apply(p, try XCTUnwrap(try PalletBoxes.action("B", all[0], "4", false)))
        XCTAssertEqual(["6 on A"], try PalletBoxes.sources(p, "B").map { $0.place })
        XCTAssertEqual(["4 on B"], try PalletBoxes.sources(p, "A").map { $0.place })
        XCTAssertNil(try PalletBoxes.action("B", all[0], "", false))
        XCTAssertNil(try PalletBoxes.action("B", all[0], "0", false))
    }

    func testANewBoxIsKeptInCentimetresAndKilograms() throws {
        let line: PyDict = try XCTUnwrap(try PalletBoxes.line(typed(" Lamps ", "10"), "Columbus, OH", "in", "lb"))
        XCTAssertEqual("Lamps", Docs.str(line, "sku"))
        XCTAssertEqual("Columbus, OH", Docs.str(line, "destination"))
        XCTAssertEqual(10, Docs.integer(line, "quantity", 0))
        XCTAssertEqual(50.8, try XCTUnwrap(Docs.num(line, "length_cm")), accuracy: 0.001)
        XCTAssertEqual(30.48, try XCTUnwrap(Docs.num(line, "height_cm")), accuracy: 0.001)
        XCTAssertEqual(8.165, try XCTUnwrap(Docs.num(line, "weight_kg")), accuracy: 0.001)
        var light: PalletBoxes.Typed = typed("", "1")
        light.weight = ""
        let other: PyDict = try XCTUnwrap(try PalletBoxes.line(light, "", "in", "lb"))
        XCTAssertEqual("Box", Docs.str(other, "sku"))
        XCTAssertNil(Docs.num(other, "weight_kg"))
    }

    func testItIsSaidWhatIsMissing() throws {
        XCTAssertEqual("Enter the length of the box.", try PalletBoxes.problem(PalletBoxes.Typed()))
        var t: PalletBoxes.Typed = typed("Lamps", "0")
        XCTAssertEqual("Enter how many boxes, 1 or more.", try PalletBoxes.problem(t))
        t.count = "2"
        XCTAssertNil(try PalletBoxes.problem(t))
        t.weight = "heavy"
        XCTAssertEqual("The weight is not a number. Leave it empty if it is not known.", try PalletBoxes.problem(t))
        XCTAssertNil(try PalletBoxes.line(t, "", "in", "lb"))
    }
}
