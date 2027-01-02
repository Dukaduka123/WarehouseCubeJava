import Foundation
import XCTest
@testable import WarehouseCubeKit

final class PalletSizeTest: XCTestCase {
    private func settings(_ project: PyDict) throws -> PyDict {
        return try XCTUnwrap(try Docs.map(project, "pallet_settings"))
    }

    private func apply(_ project: PyDict, _ action: PyDict) throws -> PyDict {
        return try Warehouse.apply(project, action, PalletizeCases.extra()).project
    }

    /** A project nobody has touched, with two pallets. */
    private func start() throws -> PyDict {
        var p: PyDict = try Warehouse.prepare(try Project.newProject(PyDict(), Docs.of("length", "in", "weight", "lb")))
        for label in ["A", "B"] {
            p = try apply(p, try PalletsLogic.createAction(label))
        }
        return p
    }

    private func base(_ project: PyDict, _ at: Int) throws -> PyDict {
        return try Warehouse.baseOf(project, try Docs.maps(project, "pallets").a[at])
    }

    func testTheUsualSizeIsThereFromTheStart() throws {
        let p: PyDict = try start()
        XCTAssertEqual("48x40", PalletSize.choice(try settings(p)))
        XCTAssertEqual("48 × 40 in", try PalletSize.words(try settings(p), "in"))
        XCTAssertEqual("6 in high, loaded up to 72 in", try PalletSize.heightWords(try settings(p), "in"))
        XCTAssertEqual("48 × 40 in", try PalletSize.words(try base(p, 0), "in"))
        XCTAssertFalse(try PalletSize.own(try Docs.maps(p, "pallets").a[0]))
    }

    func testAnotherSizeIsForAllPalletsOrForOne() throws {
        var p: PyDict = try start()
        let square: PyDict = try XCTUnwrap(try PalletSize.patch("42x42"))
        p = try apply(p, try PalletsLogic.settingsAction(square))
        XCTAssertEqual("42x42", PalletSize.choice(try base(p, 0)))

        let first: PyDict = try Docs.maps(p, "pallets").a[0]
        p = try apply(p, try PalletsLogic.patchAction("A", try PalletSize.ownPatch(first, Docs.of("length_cm", 100.0))))
        let changed: PyDict = try Docs.maps(p, "pallets").a[0]
        p = try apply(p, try PalletsLogic.patchAction("A", try PalletSize.ownPatch(changed, Docs.of("deck_height_cm", 0.0))))
        XCTAssertEqual(100, Docs.num(try base(p, 0), "length_cm"))
        XCTAssertEqual(106.68, Docs.num(try base(p, 0), "width_cm"))
        XCTAssertEqual(0, Docs.num(try base(p, 0), "deck_height_cm"))
        XCTAssertEqual(PalletSize.OTHER, PalletSize.choice(try base(p, 0)))
        XCTAssertTrue(try PalletSize.own(try Docs.maps(p, "pallets").a[0]))
        XCTAssertEqual("42x42", PalletSize.choice(try base(p, 1)))

        p = try apply(p, try PalletsLogic.patchAction("A", try PalletSize.sharedPatch()))
        XCTAssertEqual("42x42", PalletSize.choice(try base(p, 0)))
        XCTAssertFalse(try PalletSize.own(try Docs.maps(p, "pallets").a[0]))
    }

    func testTheSizesToChooseFrom() throws {
        for s in PalletSize.STANDARD {
            XCTAssertEqual(s.key, PalletSize.choice(try PalletSize.patch(s.key)))
        }
        let usual: PyDict? = try PalletSize.patch("48x40")
        XCTAssertEqual("48 × 40 in · standard", try PalletSize.options(usual, "in").first?.label)
        XCTAssertEqual(PalletSize.STANDARD.count, try PalletSize.options(usual, "in").count)
        XCTAssertEqual(PalletSize.OTHER, try PalletSize.options(Docs.of("length_cm", 90.0, "width_cm", 90.0), "in").last?.value)
        XCTAssertNil(try PalletSize.patch(PalletSize.OTHER))
    }
}
