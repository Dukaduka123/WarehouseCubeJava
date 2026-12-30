import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The data model and the small functions around it, against reference results. */
final class ModelsReferenceTest: XCTestCase {
    // PORT: a `static let` cannot throw; the reference file is part of the repository, so reading it
    // cannot fail in practice.
    private static let REF: PyDict = try! Golden.loadMap("engine/models.json")

    // PORT: helper. JUnit's `assertEquals(message, assertThrows(IllegalArgumentException.class, () -> ...).getMessage())`.
    private func assertRefused<T>(_ message: String, _ run: @autoclosure () throws -> T,
                                  file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertThrowsError(try run(), file: file, line: line) { e in
            XCTAssertTrue(e is IllegalArgumentException, file: file, line: line)
            assertEquals(message, jMessage(e), "", file: file, line: line)
        }
    }

    func testItemsOrientationsAndOrderingKeys() throws {
        let got = PyList()
        for r in try Py.maps(ModelsReferenceTest.REF.get("items")) {
            let it = try EngineCases.item(Py.map(r.get("item")))
            let out = PyDict()
            out.put("item", r.get("item"))
            out.put("volume", it.volume())
            out.put("rotation_mode", it.rotationMode())
            out.put("top_load_limit", it.topLoadLimit())
            let orientations = PyList()
            for d in it.orientations() {
                orientations.add(EngineCases.row(d))
            }
            out.put("orientations", orientations)
            let v1 = PyList()
            for d in Packer.v1Orientations(it) {
                v1.add(EngineCases.row(d))
            }
            out.put("v1_orientations", v1)
            let keys = PyDict()
            for e in Packer.STRATEGIES.entrySet() {
                let key: Packer.Ordering = e.value
                keys.put(e.key, EngineCases.row(key(it)))
            }
            out.put("strategy_keys", keys)
            got.add(EngineCases.clean(out))
        }
        Golden.assertSame(ModelsReferenceTest.REF.get("items"), got, 0.0)
    }

    func testVariantLabels() throws {
        for o in try Py.list(ModelsReferenceTest.REF.get("variants")) {
            let row = try Py.list(o)
            assertEquals(row.get(1), try EngineCases.variant(Py.map(row.get(0))).label())
        }
        let v = Variant()
        assertEquals(Variant("largest volume first", "flat", true, 1.0, false, "points", false, false), v)
        XCTAssertEqual("tall", v.withOrient("tall").orient)
        XCTAssertEqual("flat", v.orient)
        assertEquals(v.withFill("items"), Variant("largest volume first").withFill("items"))
        XCTAssertEqual(1, JSet<Variant>(JList<Variant>.of(v, Variant())).size())
    }

    func testSlabThickness() throws {
        for o in try Py.list(ModelsReferenceTest.REF.get("slab_size")) {
            let row = try Py.list(o)
            assertEquals(row.get(1), Packer.slabSize(try EngineCases.items(row.get(0))))
        }
    }

    func testTrucksAndStructures() throws {
        let got = PyList()
        for o in try Py.list(ModelsReferenceTest.REF.get("trucks")) {
            let doc = try Py.map(Py.list(o).get(0))
            let t = try EngineCases.truck(doc)
            let obstacles = PyList()
            for ob in t.obstacles {
                obstacles.add(Py.listOf(ob.x2(), ob.y2(), ob.z2(), ob.volume()))
            }
            got.add(Py.listOf(doc, t.volume(), t.usableVolume(), t.doorW(), t.doorH(), obstacles))
        }
        Golden.assertSame(ModelsReferenceTest.REF.get("trucks"), got, 0.0)
    }

    func testOptionsAndTheirRules() throws {
        let probe = JList<ItemType>.of(ItemType("Z1", "Z1", 1, 1, 1).withZone("own").withCategory("Food"),
                ItemType("Z2", "Z2", 1, 1, 1).withCategory("Food"),
                ItemType("Z3", "Z3", 1, 1, 1).withCategory("Chem"), ItemType("Z4", "Z4", 1, 1, 1))
        let names = JList<String>.of("Food", "Chem", "Paper", "", "*", "Other")
        let got = PyList()
        for r in try Py.maps(ModelsReferenceTest.REF.get("options")) {
            let opts = try EngineCases.options(Py.map(r.get("options")))
            let out = PyDict()
            out.put("options", r.get("options"))
            out.put("has_rules", opts.hasRules())
            out.put("stop_order", opts.stopOrder())
            out.put("mode", opts.mode)
            out.put("min_support", opts.minSupport)
            out.put("require_centered_support", opts.requireCenteredSupport)
            out.put("enforce_access", opts.enforceAccess)
            out.put("reach_limit", opts.reachLimit)
            out.put("weight_guard_ratio", opts.weightGuardRatio)
            let may = PyList()
            for a in names {
                for b in names {
                    may.add(Py.listOf(a, b, opts.mayStack(a, b)))
                }
            }
            out.put("may_stack", may)
            let zones = PyList()
            for it in probe {
                zones.add(opts.zoneOf(it))
            }
            out.put("zone_of", zones)
            got.add(out)
        }
        Golden.assertSame(ModelsReferenceTest.REF.get("options"), got, 0.0)
    }

    func testDefaultOptions() throws {
        let d = PackOptions()
        let h: HandlingRates = d.handling
        let rates: PyDict = Py.dict("base_s", h.baseS, "pallet_s", h.palletS, "walk_m_s", h.walkMS,
                "staging_m", h.stagingM, "lift_s", h.liftS, "lift_above_cm", h.liftAboveCm,
                "heavy_kg", h.heavyKg, "heavy_factor", h.heavyFactor, "loaders", h.loaders)
        let got: PyDict = Py.dict("mode", d.mode, "min_support", d.minSupport,
                "require_centered_support", d.requireCenteredSupport, "enforce_access", d.enforceAccess,
                "reach_limit", d.reachLimit, "walk_width", d.walkWidth, "weight_guard_ratio", d.weightGuardRatio,
                "cog_target", d.cogTarget, "enforce_stop_order", d.enforceStopOrder, "time_limit", d.timeLimit,
                "max_alternatives", d.maxAlternatives, "strategies", d.strategies,
                "tip_free_ratio", d.tipFreeRatio, "tip_lean_ratio", d.tipLeanRatio, "keep_groups", d.keepGroups,
                "handling", rates)
        Golden.assertSame(ModelsReferenceTest.REF.get("defaults"), got, 0.0)
        XCTAssertTrue(d.stackMatrix.isEmpty() && d.segregation.isEmpty() && d.zones.isEmpty() && d.categoryZones.isEmpty()
                && d.equipmentRules.isEmpty() && d.splitGroups.isEmpty() && d.sets.isEmpty())
        assertEquals(d, try PackOptions.builder().build())
        let legacy = try PackOptions.legacy()
        XCTAssertEqual("max_volume", legacy.mode)
        XCTAssertFalse(legacy.requireCenteredSupport)
        XCTAssertFalse(legacy.enforceAccess)
        XCTAssertNil(legacy.reachLimit)
        XCTAssertNil(legacy.weightGuardRatio)
        XCTAssertEqual(0.75, legacy.minSupport)
    }

    func testInvalidOptionsAreRefusedWithTheReason() throws {
        let errors = try Py.list(ModelsReferenceTest.REF.get("errors"))
        XCTAssertTrue(errors.size() >= 20)
        for o in errors {
            let row = try Py.list(o)
            XCTAssertThrowsError(try EngineCases.options(Py.map(row.get(0))), jStr(row.get(0))) { e in
                XCTAssertTrue(e is IllegalArgumentException, jStr(row.get(0)))
                assertEquals(row.get(1), jMessage(e))
            }
        }
    }

    func testChangedCopiesAreCheckedToo() throws {
        let base = PackOptions()
        assertRefused("min_support must be greater than 0 and at most 1.", try base.withMinSupport(0.0))
        assertRefused("reach_limit cannot be negative.", try base.withReachLimit(-0.5))
        assertRefused("weight_guard_ratio must be positive.", try base.withWeightGuardRatio(0.0))
        assertRefused("cog_target must be between 0 and 1.", try base.withCogTarget(2.0))
        assertRefused("Unknown optimization mode 'quick'. Expected one of ('max_volume', 'max_items', 'max_priority', "
                        + "'min_length', 'weight_balance', 'delivery_stop', 'max_orders', 'fast_loading', 'balanced').",
                try base.withMode("quick"))
        assertRefused("Unknown segregation kind 'near'.",
                try base.withSegregation(JList<Segregation>.of(Segregation("A", "B", "near"))))
        assertRefused("A separation distance cannot be negative.",
                try base.withSegregation(JList<Segregation>.of(Segregation("A", "B", "distance", -1.0))))
        let nose = JMap<String, PackOptions.Span>()
        nose.put("nose", PackOptions.Span(50.0, 10.0))
        assertRefused("Loading zone 'nose' must run from a smaller to a larger distance.",
                try base.withZones(nose))
        assertRefused("Product set 'Kit' needs at least one item, each with a quantity of 1 or more.",
                try base.withSets(JList<ProductSet>.of(ProductSet.of("Kit", "A", 0))))
        assertRefused("Product set 'Kit': an item can be part of one set only, and once.",
                try base.withSets(JList<ProductSet>.of(ProductSet.of("Kit", "A", 1, "A", 1))))
        // a valid change gives a new object and leaves the first alone
        let other = try base.withMode("max_items").withTimeLimit(3.0).withMaxAlternatives(2)
        XCTAssertEqual("balanced", base.mode)
        XCTAssertEqual("max_items", other.mode)
        XCTAssertEqual(3.0, other.timeLimit)
        XCTAssertEqual(2, other.maxAlternatives)
        XCTAssertFalse(base === other)
        assertEquals(base, try other.withMode("balanced").withTimeLimit(10.0).withMaxAlternatives(5))
        XCTAssertTrue(try base.withEnforceStopOrder(true).stopOrder())
        XCTAssertTrue(try base.withMode("delivery_stop").stopOrder())
        XCTAssertFalse(try base.withMode("delivery_stop").withEnforceStopOrder(false).stopOrder())
        // values set directly are checked on request
        let direct = PackOptions()
        direct.minSupport = 7.0
        XCTAssertThrowsError(try direct.validate()) { e in
            XCTAssertTrue(e is IllegalArgumentException)
        }
    }

    func testCopiesOfTheMutableClasses() throws {
        let it = ItemType("A", "Box", 60, 40, 30, 5.0, 12)
        let more = it.withQuantity(20).withGroup("")
        XCTAssertEqual(12, it.quantity)
        XCTAssertEqual(20, more.quantity)
        assertEquals(it, more.withQuantity(12))
        assertEquals(it, it.copy())
        XCTAssertFalse(it === it.copy())
        XCTAssertEqual("any", it.rotationMode())
        XCTAssertEqual("upright", it.withRotatable(false).rotationMode())
        XCTAssertEqual("fixed", it.withRotatable(false).withRotation("fixed").rotationMode())
        XCTAssertEqual(Models.INF, it.topLoadLimit())
        XCTAssertEqual(0.0, it.withFragile(true).topLoadLimit())
        XCTAssertEqual(15.0, it.withFragile(true).withMaxLoad(15.0).topLoadLimit())
        XCTAssertEqual(0.0, it.withMaxLoad(-3.0).topLoadLimit())

        let p = Placement(3, it, 2, 10.0, 20.0, 0.0, 40.0, 60.0, 30.0, 1)
        let moved = p.withY(100.0)
        XCTAssertEqual(20.0, p.y)
        XCTAssertEqual(100.0, moved.y)
        XCTAssertEqual(160.0, moved.y2())
        XCTAssertEqual(50.0, p.x2())
        XCTAssertEqual(30.0, p.z2())
        XCTAssertTrue(it === moved.item)
        assertEquals(p, p.copy())
        XCTAssertEqual("spun", p.turn())
        XCTAssertTrue(p.rotated())
        XCTAssertEqual("none", p.withL(60.0).withW(40.0).turn())
        XCTAssertEqual("end", p.withL(30.0).withW(40.0).withH(60.0).turn())
        XCTAssertEqual("side", p.withL(60.0).withW(30.0).withH(40.0).turn())
        XCTAssertEqual("unchecked", p.access)
        XCTAssertEqual(1.0, p.support)
        XCTAssertEqual(0, p.on.length)
        XCTAssertTrue(more === p.withItem(more).item)

        let truck = Truck(600, 240, 240)
        XCTAssertEqual(Models.INF, truck.maxWeight)
        XCTAssertEqual(240.0, truck.doorW())
        XCTAssertEqual(200.0, truck.withDoorWidth(200.0).doorW())
        XCTAssertEqual(240.0, truck.withDoorWidth(300.0).doorW())
        assertEquals(truck, truck.copy())
        let well = Obstacle("Well", 300, 0, 0, 100, 30, 20, "wheel_well")
        XCTAssertTrue(well.solid)
        XCTAssertFalse(well.bears)
        XCTAssertNil(well.maxLoad)
        XCTAssertEqual(60000.0, well.volume())
        XCTAssertEqual(1, truck.withObstacles(JList<Obstacle>.of(well)).obstacles.size())
        let usable: Double = 600.0 * 240 * 240 - 60000.0
        XCTAssertEqual(usable, truck.withObstacles(JList<Obstacle>.of(well)).usableVolume())

        let res = PackResult(truck, JList<Placement>.of(p))
        let flipped = res.withPlacements(JList<Placement>.of(moved))
        XCTAssertEqual(1, res.placements.size())
        XCTAssertTrue(p === res.placements.get(0))
        XCTAssertTrue(moved === flipped.placements.get(0))
        XCTAssertTrue(res.unplaced === flipped.unplaced)
        XCTAssertFalse(res === res.copy())
        XCTAssertEqual(72000.0, res.usedVolume())
        XCTAssertEqual(5.0, res.usedWeight())
        XCTAssertEqual(50.0, res.loadLength())
        XCTAssertEqual(0.0, PackResult(truck).loadLength())
        let share: Double = 72000.0 / (600.0 * 240 * 240)
        XCTAssertEqual(share, res.volumeUtilization())
        assertEquals(JList<JList<Double>>.of(JList<Double>.of(1.0, 10.0, 20.0, 0.0, 40.0, 60.0, 30.0)), res.signature())
        XCTAssertFalse(res.signature().equals(flipped.signature()))
        assertEquals(Unplaced(0, it, 3, "space"), Unplaced(0, it, 1, "space").withCount(3))
    }

    func testConstants() throws {
        XCTAssertEqual(1e-6, Models.EPS)
        assertEquals(JList<String>.of("any", "upright", "fixed"), Models.ROTATIONS)
        assertEquals(JList<String>.of("any", "floor", "top"), Models.PLACEMENTS)
        assertEquals(JList<String>.of("length", "width", "height"), Models.AXES)
        XCTAssertEqual("*", Models.ANY)
        assertEquals(JList<String>.of("carton", "pallet", "crate", "long", "appliance", "furniture", "irregular"),
                Models.FREIGHT_TYPES)
        assertEquals(JList<String>(Models.MODE_LABELS.keySet()), Models.MODES)
        assertEquals("Balanced overall optimization", Models.MODE_LABELS.get("balanced"))
        assertEquals("Maximum volume utilization", Models.MODE_LABELS.get("max_volume"))
        assertEquals(JList<String>.of("wheel_well", "refrigeration_unit", "beam", "shelf", "raised_floor", "obstruction",
                "keep_clear"), Models.OBSTACLE_KINDS)
    }

    func testLengthsAndSizesInTexts() throws {
        let got = PyList()
        for o in try Py.list(ModelsReferenceTest.REF.get("formats")) {
            let x: Double = try Py.f(Py.list(o).get(0))
            got.add(Py.listOf(x, Instructions.fmtLength(x), Instructions.fmtLength(x, "in"), Instructions.fmtSize(x),
                    Instructions.fmtSize(x, "in"), Instructions.num(x)))
        }
        Golden.assertSame(ModelsReferenceTest.REF.get("formats"), got, 0.0)
    }

    func testOrdersAndSetsThatAreNotComplete() throws {
        for r in try Py.maps(ModelsReferenceTest.REF.get("together")) {
            let items = try EngineCases.items(r.get("items"))
            let loaded = try ModelsReferenceTest.pairs(r.get("loaded"))
            let firstStep: JMap<Int, Int>? = try r.get("first_step") == nil ? nil : ModelsReferenceTest.pairs(r.get("first_step"))
            let exemptTexts: JList<String> = try EngineCases.must(EngineCases.texts(r.get("exempt")))
            let exempt = JSet<String>(exemptTexts)
            let sets = try EngineCases.productSets(r.get("sets"))
            let groups = PyList()
            for g in Verify.incompleteGroups(items, loaded, firstStep, exempt) {
                groups.add(Py.listOf(g.group, g.step, g.have, g.want))
            }
            Golden.assertSame(r.get("incomplete_groups"), groups, 0.0)
            let counts = PyList()
            for c in try Verify.setCounts(sets, items, loaded) {
                let have = PyList()
                for e in c.have.entrySet() {
                    have.add(Py.listOf(e.key, e.value))
                }
                counts.add(Py.listOf(c.set.name, have, c.complete))
            }
            Golden.assertSame(r.get("set_counts"), counts, 0.0)
            let gaps = PyList()
            for g in try Verify.incompleteSets(sets, items, loaded, firstStep) {
                gaps.add(Py.listOf(g.set.name, g.step, g.detail))
            }
            Golden.assertSame(r.get("incomplete_sets"), gaps, 0.0)
        }
    }

    func testUnitsInTheOrderOfTheFirstEngineVersion() throws {
        for o in try Py.list(ModelsReferenceTest.REF.get("expand")) {
            let row = try Py.list(o)
            let got = PyList()
            let key: Packer.Ordering = try EngineCases.must(Packer.STRATEGIES.get(Py.s(row.get(1))))
            for u in Packer.expand(try EngineCases.items(row.get(0)), key) {
                got.add(Py.listOf(u.item.itemId, u.unit))
            }
            Golden.assertSame(row.get(2), got, 0.0)
        }
    }

    private static func pairs(_ rows: Any?) throws -> JMap<Int, Int> {
        let out = JMap<Int, Int>()
        for o in try Py.list(rows) {
            let row = try Py.list(o)
            let k: Int = try EngineCases.must(EngineCases.whole(row.get(0)))
            let v: Int = try EngineCases.must(EngineCases.whole(row.get(1)))
            out.put(k, v)
        }
        return out
    }
}
