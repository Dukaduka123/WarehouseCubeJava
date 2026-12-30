import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * The search over packing variants, the ranking of finished plans and the entry points built on
 * them, against reference results (parity/make_engine_rest_golden.py).
 *
 * Every search has a time limit of 600 seconds where the slowest needs about one: the
 * reference results were only written after checking, search by search, that every variant was
 * run and nothing was left behind for lack of time. The number of variants run is part of what is
 * compared here, so a search cut short would fail. Only `elapsed` is not compared.
 */
final class OptimizerReferenceTest: XCTestCase {

    private static func more() throws -> PyDict {
        return try Golden.loadMap("engine/optimizer_more.json")
    }

    func testVariantsForEveryObjectiveAndKindOfFreight() throws {
        let cases = try Py.list(Golden.load("engine/variants.json"))
        let n: Int = try RestCases.replay("variants.json", cases, { (c: PyDict) throws -> Any? in
            do {
                let out = PyList()
                for v in try Optimizer.buildVariants(RestCases.options(Py.map(c.get("options"))),
                        EngineCases.items(c.get("items"))) {
                    out.add(try RestCases.variantDoc(v))
                }
                return out
            } catch let e as IllegalArgumentException {
                return try RestCases.errorDoc(e)
            }
        })
        XCTAssertTrue(n >= 200, "cases: " + String(n))
    }

    func testWholeSearches() throws {
        let cases = try Py.list(Golden.load("engine/optimize.json"))
        let n: Int = try RestCases.replay("optimize.json", cases, { (c: PyDict) throws -> Any? in
            do {
                let o = try Optimizer.optimize(EngineCases.truck(Py.map(c.get("truck"))),
                        EngineCases.items(c.get("items")), RestCases.options(Py.map(c.get("options"))))
                return try RestCases.optimizationDoc(o, c.get("expected"))
            } catch let e as IllegalArgumentException {
                return try RestCases.errorDoc(e)
            }
        })
        XCTAssertTrue(n >= 230, "cases: " + String(n))
    }

    func testSeveralObjectivesSideBySide() throws {
        let cases = try Py.list(OptimizerReferenceTest.more().get("compare"))
        let n: Int = try RestCases.replay("compare", cases, { (c: PyDict) throws -> Any? in
            let modes: JList<String> = try EngineCases.must(EngineCases.texts(c.get("modes")))
            let o = try Optimizer.compare(EngineCases.truck(Py.map(c.get("truck"))),
                    EngineCases.items(c.get("items")), RestCases.options(Py.map(c.get("options"))),
                    modes)
            return try RestCases.optimizationDoc(o, c.get("expected"))
        })
        XCTAssertTrue(n >= 9)
    }

    func testAddingFreightToALoad() throws {
        let cases = try Py.list(OptimizerReferenceTest.more().get("extend"))
        let n: Int = try RestCases.replay("extend", cases, { (c: PyDict) throws -> Any? in
            do {
                let items = try EngineCases.items(c.get("items"))
                let standing = JList<Placement>()
                for row in try Py.list(c.get("standing")) {
                    let r = try Py.list(row)
                    let line: Int = try EngineCases.must(EngineCases.whole(r.get(0)))
                    // a line that is not in the list still needs an item to stand for it
                    let item: ItemType = line >= 0 && line < items.size() ? items.get(line) : items.get(0)
                    let unit: Int = try EngineCases.must(EngineCases.whole(r.get(1)))
                    let x: Double = try EngineCases.must(EngineCases.num(r.get(2)))
                    let y: Double = try EngineCases.must(EngineCases.num(r.get(3)))
                    let z: Double = try EngineCases.must(EngineCases.num(r.get(4)))
                    let l: Double = try EngineCases.must(EngineCases.num(r.get(5)))
                    let w: Double = try EngineCases.must(EngineCases.num(r.get(6)))
                    let h: Double = try EngineCases.must(EngineCases.num(r.get(7)))
                    standing.add(Placement(standing.size() + 1, item, unit, x, y, z, l, w, h, line))
                }
                let o = try Optimizer.extend(EngineCases.truck(Py.map(c.get("truck"))), standing, items,
                        RestCases.options(Py.map(c.get("options"))))
                return try RestCases.optimizationDoc(o, c.get("expected"))
            } catch let e as IllegalArgumentException {
                return try RestCases.errorDoc(e)
            }
        })
        XCTAssertTrue(n >= 20, "cases: " + String(n))
    }

    func testOnePassThatKeepsOrdersAndSetsWhole() throws {
        let cases = try Py.list(OptimizerReferenceTest.more().get("plan_pass"))
        let n: Int = try RestCases.replay("plan_pass", cases, { (c: PyDict) throws -> Any? in
            let items = try EngineCases.items(c.get("items"))
            let standing: JList<Placement>? = try c.get("standing") == nil ? nil : EngineCases.placements(c.get("standing"), items)
            let res = try Optimizer.planPass(EngineCases.truck(Py.map(c.get("truck"))), items,
                    RestCases.options(Py.map(c.get("options"))), EngineCases.variant(Py.map(c.get("variant"))), nil, nil,
                    standing)
            return try RestCases.resultDoc(res, c.get("expected"))
        })
        XCTAssertTrue(n >= 27, "cases: " + String(n))
    }

    func testTheEntryPointOfTheFirstVersion() throws {
        for throughPacker in [false, true] {
            let cases = try Py.list(OptimizerReferenceTest.more().get("pack"))
            let n: Int = try RestCases.replay("pack", cases, { (c: PyDict) throws -> Any? in
                do {
                    let truck = try EngineCases.truck(Py.map(c.get("truck")))
                    let items = try EngineCases.items(c.get("items"))
                    let strategies: JList<String>? = try EngineCases.texts(c.get("strategies"))
                    let options: PackOptions? = try RestCases.optionsOrNull(c.get("options"))
                    let res: PackResult = try throughPacker ? Packer.pack(truck, items, strategies, options)
                            : Optimizer.pack(truck, items, strategies, options)
                    return try RestCases.resultDoc(res, c.get("expected"))
                } catch let e as IllegalArgumentException {
                    return try RestCases.errorDoc(e)
                }
            })
            XCTAssertTrue(n >= 6)
        }
    }

    func testRankingForEveryObjective() throws {
        let cases = try Py.list(OptimizerReferenceTest.more().get("rank"))
        let n: Int = try RestCases.replay("rank", cases, { (c: PyDict) throws -> Any? in
            let o = try Optimizer.optimize(EngineCases.truck(Py.map(c.get("truck"))),
                    EngineCases.items(c.get("items")), RestCases.options(Py.map(c.get("options"))))
            let alts: JList<PackResult> = o.alternatives
            let count: Int = try EngineCases.must(EngineCases.whole(c.get("count")))
            XCTAssertEqual(count, alts.size())
            let reversed = JList<PackResult>(alts)
            reversed.reverse()
            let orders = PyDict()
            let modes = JList<String>(Models.MODES)
            modes.add("something else")
            for mode in modes {
                for back in [false, true] {
                    let order = PyList()
                    for r in try Optimizer.rank(mode, back ? reversed : alts) {
                        var at = -1
                        for i in 0..<alts.size() {
                            if alts.get(i) === r {
                                at = i
                                break
                            }
                        }
                        order.add(at)
                    }
                    orders.put(mode + " / " + (back ? "reversed" : "as ranked"), order)
                }
            }
            return orders
        })
        XCTAssertTrue(n >= 5)
        XCTAssertTrue(try Optimizer.rank("balanced", JList<PackResult>()).isEmpty())
    }

    func testFreightAndTrailersThatAreRefused() throws {
        let cases = try Py.list(OptimizerReferenceTest.more().get("errors"))
        let n: Int = try RestCases.replay("errors", cases, { (c: PyDict) throws -> Any? in
            do {
                _ = try Optimizer.optimize(EngineCases.truck(Py.map(RestCases.revive(c.get("truck")))),
                        EngineCases.items(RestCases.revive(c.get("items"))), RestCases.options(Py.map(c.get("options"))))
                return "accepted"
            } catch let e as IllegalArgumentException {
                return try RestCases.errorDoc(e)
            }
        })
        XCTAssertTrue(n >= 50, "cases: " + String(n))
    }

    func testStructuresThatTouchAreFine() throws {
        let obstacles = JList<Obstacle>.of(
                Obstacle("Well", 100, 0, 0, 50, 30, 20, "wheel_well", false, nil, false, true),
                Obstacle("Next", 150, 0, 0, 50, 30, 20, "wheel_well", false, nil, false, true),
                Obstacle("Up", 100, 0, 20, 50, 30, 20, "wheel_well", false, nil, false, true))
        let truck = Truck(600, 240, 240, Models.INF, "", nil, nil, nil, nil, nil, nil, nil, obstacles)
        try Optimizer.checkObstacles(truck)
    }

    func testAnObjectiveSetAfterwardsIsCheckedByTheSearch() throws {
        let opts = PackOptions()
        opts.mode = "zz"
        XCTAssertThrowsError(try Optimizer.optimize(Truck(300, 200, 200), JList<ItemType>(), opts)) { e in
            XCTAssertTrue(e is IllegalArgumentException)
            assertEquals("Unknown optimization mode 'zz'.", jMessage(e))
        }
    }

    func testEveryNameTheEngineOffers() throws {
        XCTAssertEqual("3.0.0", Engine.ENGINE_VERSION)
        XCTAssertEqual(Optimizer.ENGINE_VERSION, Engine.ENGINE_VERSION)
        XCTAssertTrue(Models.MODES === Engine.MODES)
        XCTAssertTrue(Packer.STRATEGIES === Engine.STRATEGIES)
        let truck = Truck(300, 200, 200)
        let items = JList<ItemType>.of(ItemType("A", "Box", 60, 40, 40, 5.0, 12))
        let opts = try PackOptions.builder().mode("max_volume").timeLimit(600).build()
        let viaFacade = try Engine.optimize(truck, items, opts)
        let direct = try Optimizer.optimize(truck, items, opts)
        let directDoc: PyDict = try RestCases.optimizationDoc(direct, nil)
        let facadeDoc: PyDict = try RestCases.optimizationDoc(viaFacade, nil)
        Golden.assertSame(directDoc, facadeDoc, 0.0, ignoring: [RestCases.ELAPSED])
        XCTAssertEqual(viaFacade.variantsTotal, viaFacade.variantsRun)
    }
}
