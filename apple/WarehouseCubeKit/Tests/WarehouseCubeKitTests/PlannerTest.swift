import Foundation
import XCTest
@testable import WarehouseCubeKit

/** Plans respect the constraints, and the numbers reported for them are right. */
final class PlannerTest: XCTestCase {

    // ---- invented freight and trucks shared by the tests (sizes in centimetres, weights in kilograms)
    private static let TRUCKS: JMap<String, JList<Double>> = {
        let m = JMap<String, JList<Double>>()
        m.put("dry_van_53", JList<Double>.of(1600.2, 251.46, 274.32, 20411.66, 248.92, 269.24))
        m.put("pup_28", JList<Double>.of(833.12, 251.46, 269.24, 10205.83, 238.76, 264.16))
        m.put("box_26", JList<Double>.of(792.48, 243.84, 243.84, 4535.92, 228.6, 223.52))
        return m
    }()

    // PORT: helper. Java's `Py.dict(values)` for values that came in as a variable number of
    // arguments: Swift cannot hand such a list on to `Py.dict`.
    private static func dictOf(_ kv: [Any?]) -> PyDict {
        let m = PyDict()
        var k = 0
        while k + 1 < kv.count {
            m.put(jValue(kv[k]) as! String, kv[k + 1])
            k += 2
        }
        return m
    }

    static func truck(_ key: String, _ changes: Any?...) -> PyDict {
        let t: JList<Double> = TRUCKS.get(key)!
        let out = PyDict()
        out.put("id", "t-" + key)
        out.put("name", key)
        out.put("preset", nil)
        out.put("verified", true)
        out.put("length_cm", t[0])
        out.put("width_cm", t[1])
        out.put("height_cm", t[2])
        out.put("max_payload_kg", t[3])
        out.put("door_width_cm", t[4])
        out.put("door_height_cm", t[5])
        out.putAll(dictOf(changes))
        return out
    }

    static func line(_ sku: String, _ l: Double, _ w: Double, _ h: Double, _ qty: Int, _ weight: Double?,
                     _ more: Any?...) -> PyDict {
        let out = PyDict()
        out.put("id", "f-" + sku)
        out.put("sku", sku)
        out.put("name", sku)
        out.put("length_cm", l)
        out.put("width_cm", w)
        out.put("height_cm", h)
        out.put("quantity", qty)
        if let known = weight {
            out.put("weight_kg", known)
        } else {
            out.put("weight_kg", nil)
        }
        out.putAll(dictOf(more))
        return out
    }

    /** A small mixed load with every kind of restriction. */
    static func mixed() -> PyList {
        let out = PyList()
        out.add(line("PAL", 121.92, 101.6, 127.0, 14, 430.0, "freight_type", "pallet", "rotation", "upright",
                "max_stack", 2, "max_load_kg", 450.0))
        out.add(line("BOX-M", 60.96, 40.64, 40.64, 120, 12.7))
        out.add(line("BOX-S", 40.0, 30.0, 30.0, 150, 6.0))
        out.add(line("TV", 139.7, 20.32, 86.36, 16, 21.8, "rotation", "upright", "stackable", false, "fragile", true))
        out.add(line("DRUM", 60.96, 60.96, 88.9, 12, 190.0, "rotation", "fixed", "stackable", false,
                "floor_only", true, "freight_type", "irregular"))
        out.add(line("PIPE", 300.0, 15.0, 15.0, 20, 18.0, "freight_type", "long"))
        out.add(line("CRATE", 150.0, 110.0, 120.0, 4, 380.0, "freight_type", "crate", "rotation", "upright",
                "priority", 2))
        return out
    }

    /** More than one 53 ft trailer holds. */
    static func overflow() -> PyList {
        let out = PyList()
        out.add(line("PAL-A", 121.92, 101.6, 150.0, 40, 500.0, "freight_type", "pallet", "rotation", "upright",
                "stackable", false))
        out.add(line("PAL-B", 121.92, 101.6, 110.0, 30, 350.0, "freight_type", "pallet", "rotation", "upright",
                "max_stack", 2))
        out.add(line("BOX", 60.0, 40.0, 40.0, 400, 11.0))
        return out
    }

    static func cartonsOnly() -> PyList {
        let out = PyList()
        out.add(line("C1", 60.0, 40.0, 40.0, 300, 10.0))
        out.add(line("C2", 80.0, 60.0, 50.0, 90, 22.0))
        out.add(line("C3", 30.0, 30.0, 30.0, 200, 4.0))
        return out
    }

    static func noWeights() -> PyList {
        let out = PyList()
        out.add(line("N1", 100.0, 80.0, 60.0, 30, nil))
        out.add(line("N2", 50.0, 40.0, 30.0, 100, nil))
        return out
    }

    static func planFor(_ lines: PyList, _ truck: PyDict?, _ settings: Any?...) throws -> PyDict {
        let raw: PyDict = Py.dict("mode", "quick")
        raw.putAll(dictOf(settings))
        let normal = PyList()
        for d in try Py.maps(lines) {
            normal.add(try Planner.normalizeLine(d))
        }
        let chosen: PyDict = truck == nil ? PlannerTest.truck("dry_van_53") : truck!
        return try Planner.planTruck(Planner.normalizeTruck(chosen), normal, Planner.normalizeSettings(raw))
    }

    // PORT: JUnit plans the mixed load once before all tests (`@BeforeAll`). XCTest's class-wide
    // `setUp` cannot throw, so the plan is made when the first test asks for it, and kept.
    private static var mixedPlan: PyDict? = nil

    static func planTheMixedLoad() throws -> PyDict {
        if let made = mixedPlan {
            return made
        }
        let made: PyDict = try planFor(mixed(), nil, "mode", "balanced")
        mixedPlan = made
        return made
    }

    private static func d(_ m: PyDict, _ key: String) throws -> Double {
        return try Py.f(m.get(key))
    }

    // PORT: helper. Java's `(Long) v`: a whole number and nothing else.
    private static func long(_ v: Any?) throws -> Int {
        guard let x = jValue(v) else {
            throw NullPointerException("a value that is needed is null")
        }
        if !(x is Bool), let n = x as? Int {
            return n
        }
        throw ClassCastException("a " + String(describing: type(of: x)) + " is not a whole number")
    }

    private static func placements(_ plan: PyDict) throws -> JList<PyDict> {
        return try Py.maps(plan.get("placements"))
    }

    private static func summary(_ plan: PyDict) throws -> PyDict {
        return try Py.map(plan.get("summary"))
    }

    private static func boxes(_ plan: PyDict) throws -> JList<JList<Double>> {
        let out = JList<JList<Double>>()
        for p in try placements(plan) {
            let x: Double = try d(p, "x")
            let y: Double = try d(p, "y")
            let z: Double = try d(p, "z")
            let l: Double = try d(p, "l")
            let w: Double = try d(p, "w")
            let h: Double = try d(p, "h")
            out.add(JList<Double>.of(x, y, z, x + l, y + w, z + h))
        }
        return out
    }

    // PORT: a `Set<Object>` in Java; the codes (and the reasons and unit ids gathered the same way
    // below) are texts, so the sets are `JSet<String>` and anything else is refused.
    private static func codes(_ plan: PyDict) throws -> JSet<String> {
        let out = JSet<String>()
        for v in try Py.maps(Py.map(plan.get("validation")).get("violations")) {
            out.add(try Py.s(v.get("code")))
        }
        return out
    }

    private static func check(_ plan: PyDict, _ key: String) throws -> PyDict {
        for c in try Py.maps(Py.map(plan.get("validation")).get("checks")) {
            if (c.get("key") as? String) == key {
                return c
            }
        }
        throw AssertionError("no check " + key)
    }

    // PORT: helper. Java's `rows.stream().anyMatch(r -> value.equals(r.get(key)))`.
    private static func anyWith(_ rows: JList<PyDict>, _ key: String, _ value: String) -> Bool {
        for r in rows {
            if (r.get(key) as? String) == value {
                return true
            }
        }
        return false
    }

    // PORT: helper. Java's `set.toString()`.
    private static func shown(_ set: JSet<String>) -> String {
        return "[" + jJoin(", ", set.items()) + "]"
    }

    func testPlanIsValidAndChecked() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        let validation: PyDict = try Py.map(mixedPlan.get("validation"))
        XCTAssertTrue(Py.b(mixedPlan.get("valid")) && Py.b(validation.get("ok")))
        for c in try Py.maps(validation.get("checks")) {
            let text: String = jStr(c as Any?)
            XCTAssertTrue(Py.b(c.get("ok")), text)
        }
        let statement: String = try Py.s(PlannerTest.summary(mixedPlan).get("result_statement"))
        XCTAssertTrue(statement.jContains("not a proven optimum"))
    }

    func testFreightDoesNotOverlap() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        let bs: JList<JList<Double>> = try PlannerTest.boxes(mixedPlan)
        for i in 0..<bs.size() {       // plain pairwise check, independent of Checks.overlaps
            let a: JList<Double> = bs.get(i)
            for j in (i + 1)..<bs.size() {
                let b: JList<Double> = bs.get(j)
                let alongX: Bool = a[0] < b[3] - 1e-6 && a[3] > b[0] + 1e-6
                let alongY: Bool = a[1] < b[4] - 1e-6 && a[4] > b[1] + 1e-6
                let alongZ: Bool = a[2] < b[5] - 1e-6 && a[5] > b[2] + 1e-6
                XCTAssertFalse(alongX && alongY && alongZ)
            }
        }
    }

    func testFreightStaysInsideTheTrailer() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        let t: PyDict = try Py.map(mixedPlan.get("truck"))
        let length: Double = try PlannerTest.d(t, "length_cm")
        let width: Double = try PlannerTest.d(t, "width_cm")
        let height: Double = try PlannerTest.d(t, "height_cm")
        for b in try PlannerTest.boxes(mixedPlan) {
            XCTAssertTrue(jMin(b[0], jMin(b[1], b[2])) >= -1e-6)
            XCTAssertTrue(b[3] <= length + 1e-6 && b[4] <= width + 1e-6 && b[5] <= height + 1e-6)
        }
    }

    func testCubeUtilizationIsLoadedVolumeOverUsableVolume() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        let t: PyDict = try Py.map(mixedPlan.get("truck"))
        let length: Double = try PlannerTest.d(t, "length_cm")
        let width: Double = try PlannerTest.d(t, "width_cm")
        let height: Double = try PlannerTest.d(t, "height_cm")
        let usable: Double = length * width * height / 1e6
        var loaded: Double = 0.0
        for p in try PlannerTest.placements(mixedPlan) {
            let l: Double = try PlannerTest.d(p, "l")
            let w: Double = try PlannerTest.d(p, "w")
            let h: Double = try PlannerTest.d(p, "h")
            loaded += l * w * h
        }
        loaded /= 1e6
        let s: PyDict = try PlannerTest.summary(mixedPlan)
        XCTAssertEqual(usable, try PlannerTest.d(s, "usable_volume_m3"), accuracy: 1e-3)
        XCTAssertEqual(loaded, try PlannerTest.d(s, "loaded_volume_m3"), accuracy: 1e-3)
        XCTAssertEqual(loaded / usable, try PlannerTest.d(s, "cube_utilization"), accuracy: 1e-4)
        XCTAssertEqual(usable - loaded, try PlannerTest.d(s, "remaining_volume_m3"), accuracy: 1e-3)
    }

    func testStackingRestrictionsAreRespected() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        let lines: JList<PyDict> = try Py.maps(mixedPlan.get("lines"))
        let rows: JList<PyDict> = try PlannerTest.placements(mixedPlan)
        // PORT: a `Map<Object, ...>` by the step in Java; the steps are whole numbers
        let byStep = JMap<Int, PyDict>()
        for p in rows {
            byStep.put(try Py.i(p.get("step")), p)
        }
        for p in rows {
            let line: PyDict = lines.get(try Py.i(p.get("line")))
            if Py.b(line.get("floor_only")) {
                XCTAssertEqual(0.0, try PlannerTest.d(p, "z"), accuracy: 1e-6)
            }
            for below in try Py.list(p.get("on")) {
                let lower: PyDict = byStep.get(try Py.i(below))!
                let under: PyDict = lines.get(try Py.i(lower.get("line")))
                XCTAssertTrue(Py.b(under.get("stackable")) && !Py.b(under.get("fragile")),
                        jStr(line.get("sku")) + " stands on " + jStr(under.get("sku")))
            }
        }
        for p in rows {
            // a pallet with max_stack 2 never carries a third layer
            var chain: PyDict = p
            var level: Int = 1
            while try !Py.list(chain.get("on")).isEmpty() {
                let first: Any? = try Py.list(chain.get("on")).get(0)
                chain = byStep.get(try Py.i(first))!
                level += 1
                let limit: Any? = lines.get(try Py.i(chain.get("line"))).get("max_stack")
                if Py.truthy(limit) {
                    let most: Int = try Py.i(limit)
                    XCTAssertTrue(level <= most)
                }
            }
        }
    }

    func testOrientationRestrictionsAreRespected() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        let lines: JList<PyDict> = try Py.maps(mixedPlan.get("lines"))
        for p in try PlannerTest.placements(mixedPlan) {
            let line: PyDict = lines.get(try Py.i(p.get("line")))
            let dims: JList<Double> = JList<Double>.of(try PlannerTest.d(line, "length_cm"),
                    try PlannerTest.d(line, "width_cm"), try PlannerTest.d(line, "height_cm"))
            let l: Double = try PlannerTest.d(p, "l")
            let w: Double = try PlannerTest.d(p, "w")
            let h: Double = try PlannerTest.d(p, "h")
            if (line.get("rotation") as? String) == "fixed" {
                XCTAssertEqual(dims[0], l, accuracy: 1e-6)
                XCTAssertEqual(dims[1], w, accuracy: 1e-6)
                XCTAssertEqual(dims[2], h, accuracy: 1e-6)
            } else if (line.get("rotation") as? String) == "upright" {
                XCTAssertEqual(dims[2], h, accuracy: 1e-6)
            }
            if (line.get("freight_type") as? String) == "long" {
                XCTAssertTrue(h < jMax(dims[0], jMax(dims[1], dims[2])) - 1e-6)    // never stood on end
            }
        }
    }

    func testEveryUnitIsAccountedFor() throws {
        let plan: PyDict = try PlannerTest.planFor(PlannerTest.overflow(), nil)
        var offered: Int = 0
        for line in try Py.maps(plan.get("lines")) {
            offered += try PlannerTest.long(line.get("quantity"))
        }
        let s: PyDict = try PlannerTest.summary(plan)
        let loadedUnits: Int = try PlannerTest.long(s.get("loaded_units"))
        let unplacedUnits: Int = try PlannerTest.long(s.get("unplaced_units"))
        XCTAssertTrue(unplacedUnits > 0)
        XCTAssertEqual(offered, loadedUnits + unplacedUnits)
        assertEquals(offered, s.get("total_units"), "total_units")
        let ids = JSet<String>()
        let rows: JList<PyDict> = try PlannerTest.placements(plan)
        for p in rows {
            ids.add(try Py.s(p.get("unit_id")))
        }
        XCTAssertEqual(rows.size(), ids.size())
        for u in try Py.maps(plan.get("unplaced")) {
            XCTAssertTrue(Py.truthy(u.get("reason_text")))
        }
    }

    func testUnitsOfLinesSharingASkuStayDistinct() throws {
        let second: PyDict = PlannerTest.line("SAME", 60, 40, 40, 5, 10.0)
        second.put("id", "f-second")
        let plan: PyDict = try PlannerTest.planFor(Py.listOf(PlannerTest.line("SAME", 60, 40, 40, 5, 10.0), second), nil)
        let ids = JSet<String>()
        let owners = JSet<String>()
        let rows: JList<PyDict> = try PlannerTest.placements(plan)
        for p in rows {
            let unitId: String = try Py.s(p.get("unit_id"))
            ids.add(unitId)
            owners.add(unitId.jSplit("#").get(0))
        }
        XCTAssertEqual(10, rows.size())
        XCTAssertEqual(10, ids.size())
        XCTAssertTrue(JSet<String>.of("f-SAME", "f-second").equals(owners), PlannerTest.shown(owners))
    }

    func testPayloadLimitIsRespected() throws {
        let plan: PyDict = try PlannerTest.planFor(Py.listOf(PlannerTest.line("HEAVY", 100, 100, 100, 30, 1000.0)),
                PlannerTest.truck("dry_van_53", "max_payload_kg", 10000))
        let s: PyDict = try PlannerTest.summary(plan)
        XCTAssertTrue(Py.b(plan.get("valid")))
        XCTAssertTrue(try PlannerTest.d(s, "loaded_weight_kg") <= 10000.0)
        assertEquals(10, s.get("loaded_units"), "loaded_units")
        assertEquals("payload", try Py.maps(plan.get("unplaced")).get(0).get("reason"), "reason")
        XCTAssertEqual(1.0, try PlannerTest.d(s, "payload_utilization"), accuracy: 1e-6)
    }

    func testUnknownWeightsMakeAGeometryOnlyPlan() throws {
        let plan: PyDict = try PlannerTest.planFor(PlannerTest.noWeights(), nil)
        let s: PyDict = try PlannerTest.summary(plan)
        XCTAssertTrue(Py.b(plan.get("valid")))
        XCTAssertTrue((s.get("weight_status") as? String) == "unknown" && Py.b(s.get("geometry_only")))
        XCTAssertNil(s.get("loaded_weight_kg"))
        XCTAssertNil(s.get("payload_utilization"))
        XCTAssertNil(s.get("front_rear"))
        XCTAssertNil(s.get("left_right"))
        XCTAssertTrue(PlannerTest.anyWith(try Py.maps(plan.get("warnings")), "code", "unknown_weight"))
        let weight: PyDict = try PlannerTest.check(plan, "weight")
        let note: String = try Py.s(weight.get("note"))
        XCTAssertTrue((weight.get("applies") as? Bool) == false && note.jContains("Not verified"))
    }

    func testPartlyKnownWeightsDoNotClaimPayloadCompliance() throws {
        let lines: PyList = Py.listOf(PlannerTest.line("K", 60, 40, 40, 10, 10.0), PlannerTest.line("U", 60, 40, 40, 10, nil))
        let plan: PyDict = try PlannerTest.planFor(lines, nil)
        let s: PyDict = try PlannerTest.summary(plan)
        assertEquals("partial", s.get("weight_status"), "weight_status")
        assertEquals(10, s.get("unknown_weight_units"), "unknown_weight_units")
        XCTAssertEqual(100.0, try PlannerTest.d(s, "loaded_weight_kg"), accuracy: 1e-6)        // the known part only, labelled as such
        XCTAssertNil(s.get("payload_utilization"))
        XCTAssertNil(s.get("remaining_payload_kg"))
    }

    func testZeroWeightIsUnknownNotZero() throws {
        XCTAssertNil(try Planner.normalizeLine(PlannerTest.line("Z", 10, 10, 10, 1, 0.0)).get("weight_kg"))
        let whole: PyDict = PlannerTest.line("Z", 10, 10, 10, 1, nil)
        whole.put("weight_kg", 0)
        XCTAssertNil(try Planner.normalizeLine(whole).get("weight_kg"))
    }

    func testWeightDistributionWhenWeightsAreKnown() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        let s: PyDict = try PlannerTest.summary(mixedPlan)
        assertEquals("known", s.get("weight_status"), "weight_status")
        let fr: PyDict = try Py.map(s.get("front_rear"))
        let lr: PyDict = try Py.map(s.get("left_right"))
        let frontRear: Double = try PlannerTest.d(fr, "front_pct") + PlannerTest.d(fr, "rear_pct")
        let leftRight: Double = try PlannerTest.d(lr, "left_pct") + PlannerTest.d(lr, "right_pct")
        XCTAssertEqual(100.0, frontRear, accuracy: 0.11)
        XCTAssertEqual(100.0, leftRight, accuracy: 0.11)
        var total: Double = 0.0
        let lines: JList<PyDict> = try Py.maps(mixedPlan.get("lines"))
        for p in try PlannerTest.placements(mixedPlan) {
            total += try PlannerTest.d(lines.get(try Py.i(p.get("line"))), "weight_kg")
        }
        XCTAssertEqual(total, try PlannerTest.d(s, "loaded_weight_kg"), accuracy: 0.01)
    }

    func testOversizedFreightIsReportedWithItsReason() throws {
        let lines: PyList = Py.listOf(PlannerTest.line("BIG", 2000, 100, 100, 1, 50.0), PlannerTest.line("OK", 50, 50, 50, 2, 5.0))
        let plan: PyDict = try PlannerTest.planFor(lines, nil)
        let reasons = JSet<String>()
        for u in try Py.maps(plan.get("unplaced")) {
            reasons.add(try Py.s(u.get("reason")))
        }
        XCTAssertTrue(JSet<String>.of("size").equals(reasons), PlannerTest.shown(reasons))
        assertEquals(2, try PlannerTest.summary(plan).get("loaded_units"), "loaded_units")
        let tall: PyDict = try PlannerTest.planFor(
                Py.listOf(PlannerTest.line("TALL", 100, 100, 300, 1, 50.0, "rotation", "upright")), nil)
        // it would fit lying down, which is not allowed
        assertEquals("orientation", try Py.maps(tall.get("unplaced")).get(0).get("reason"), "reason")
    }

    func testClearancesReduceTheLoadableSpace() throws {
        let t: PyDict = PlannerTest.truck("box_26", "clearance_top_cm", 40, "clearance_rear_cm", 100)
        let plan: PyDict = try PlannerTest.planFor(PlannerTest.cartonsOnly(), t)
        XCTAssertTrue(Py.b(plan.get("valid")))
        let length: Double = try PlannerTest.d(t, "length_cm")
        let width: Double = try PlannerTest.d(t, "width_cm")
        let height: Double = try PlannerTest.d(t, "height_cm")
        for b in try PlannerTest.boxes(plan) {
            XCTAssertTrue(b[3] <= length - 100.0 + 1e-6 && b[5] <= height - 40.0 + 1e-6)
        }
        let usable: Double = (length - 100.0) * width * (height - 40.0) / 1e6
        XCTAssertEqual(usable, try PlannerTest.d(PlannerTest.summary(plan), "usable_volume_m3"), accuracy: 1e-3)
    }

    func testFreightKeepsClearOfBuiltInStructures() throws {
        let s: PyDict = Py.dict("name", "Wheel well", "kind", "wheel_well", "x_cm", 300, "y_cm", 0, "z_cm", 0,
                "length_cm", 150, "width_cm", 40, "height_cm", 35)
        let plan: PyDict = try PlannerTest.planFor(PlannerTest.cartonsOnly(),
                PlannerTest.truck("box_26", "structures", Py.listOf(s)))
        XCTAssertTrue(Py.b(plan.get("valid")))
        for b in try PlannerTest.boxes(plan) {
            let alongX: Bool = b[0] < 450.0 - 1e-6 && b[3] > 300.0 + 1e-6
            let within: Bool = b[1] < 40.0 - 1e-6 && b[2] < 35.0 - 1e-6
            XCTAssertFalse(alongX && within)
        }
        let obstacles: PyDict = try PlannerTest.check(plan, "obstacles")
        XCTAssertTrue(Py.b(obstacles.get("applies")) && Py.b(obstacles.get("ok")))
    }

    func testTruckProblemsAreReported() throws {
        let noLength: PyDict = Py.dict("length_cm", 0, "width_cm", 200, "height_cm", 200)
        XCTAssertFalse(try Planner.truckProblems(Planner.normalizeTruck(noLength)).isEmpty())
        let wideDoor: PyDict = PlannerTest.truck("dry_van_53", "door_width_cm", 999)
        XCTAssertFalse(try Planner.truckProblems(Planner.normalizeTruck(wideDoor)).isEmpty())
        let outside: PyDict = Py.dict("name", "X", "kind", "obstruction", "x_cm", 5000, "y_cm", 0, "z_cm", 0,
                "length_cm", 10, "width_cm", 10, "height_cm", 10)
        let withOutside: PyDict = PlannerTest.truck("dry_van_53", "structures", Py.listOf(outside))
        XCTAssertFalse(try Planner.truckProblems(Planner.normalizeTruck(withOutside)).isEmpty())
        XCTAssertTrue(try Planner.truckProblems(Planner.normalizeTruck(PlannerTest.truck("dry_van_53"))).isEmpty())
    }

    func testLoadingSequenceIsCompleteAndAccessible() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        var n: Int = 0
        for p in try PlannerTest.placements(mixedPlan) {
            n += 1
            assertEquals(n, p.get("step"), "step")
            assertEquals("clear", p.get("access"), "access")
            let step: Int = try PlannerTest.long(p.get("step"))
            for below in try Py.list(p.get("on")) {
                let lower: Int = try PlannerTest.long(below)
                XCTAssertTrue(lower < step)
            }
            let instruction: String = try Py.s(p.get("instruction"))
            XCTAssertTrue(instruction.hasPrefix("Load ") && Py.truthy(p.get("instruction_in")))
        }
    }

    func testMaximumCubeIsNeverWorseThanBalanced() throws {
        let balanced: PyDict = try PlannerTest.planFor(PlannerTest.mixed(), PlannerTest.truck("box_26"), "mode", "balanced")
        let best: PyDict = try PlannerTest.planFor(PlannerTest.mixed(), PlannerTest.truck("box_26"), "mode", "max_cube",
                "time_limit_s", 8)
        XCTAssertTrue(Py.b(best.get("valid")))
        let bestSummary: PyDict = try PlannerTest.summary(best)
        let balancedSummary: PyDict = try PlannerTest.summary(balanced)
        let bestCube: Double = try PlannerTest.d(bestSummary, "cube_utilization")
        let balancedCube: Double = try PlannerTest.d(balancedSummary, "cube_utilization")
        XCTAssertTrue(bestCube >= balancedCube - 1e-9)
        let bestRun: Int = try PlannerTest.long(bestSummary.get("variants_run"))
        let balancedRun: Int = try PlannerTest.long(balancedSummary.get("variants_run"))
        XCTAssertTrue(bestRun > balancedRun)
    }

    private static func key(_ plan: PyDict) throws -> PyList {
        let out = PyList()
        for p in try placements(plan) {
            out.add(Py.listOf(p.get("unit_id"), p.get("x"), p.get("y"), p.get("z"), p.get("l"), p.get("w"), p.get("h")))
        }
        return out
    }

    func testSearchIsRepeatable() throws {
        let a: PyDict = try PlannerTest.planFor(PlannerTest.cartonsOnly(), PlannerTest.truck("pup_28"), "mode", "balanced",
                "time_limit_s", 600)
        let b: PyDict = try PlannerTest.planFor(PlannerTest.cartonsOnly(), PlannerTest.truck("pup_28"), "mode", "balanced",
                "time_limit_s", 600)
        let first: PyList = try PlannerTest.key(a)
        let second: PyList = try PlannerTest.key(b)
        assertEquals(first, second, "placements")
    }

    func testInputHashChangesWithWhatMatters() throws {
        let s: PyDict = try Planner.normalizeSettings(Py.dict())
        let t: PyDict = try Planner.normalizeTruck(PlannerTest.truck("dry_van_53"))
        let lines = PyList()
        for d in try Py.maps(PlannerTest.cartonsOnly()) {
            lines.add(try Planner.normalizeLine(d))
        }
        let h: String = try Planner.inputHash(Py.listOf(t), lines, s)
        let renamed: PyDict = try Py.copyMap(t)
        renamed.put("name", "renamed")
        renamed.put("note", "x")
        XCTAssertEqual(h, try Planner.inputHash(Py.listOf(renamed), lines, s))
        let lower: PyDict = try Py.copyMap(t)
        lower.put("height_cm", 250)
        XCTAssertNotEqual(h, try Planner.inputHash(Py.listOf(lower), lines, s))
        let changed: PyList = try Py.list(Py.deepCopy(lines))
        let first: PyDict = try Py.map(changed.get(0))
        first.put("quantity", try PlannerTest.long(first.get("quantity")) + 1)
        XCTAssertNotEqual(h, try Planner.inputHash(Py.listOf(t), changed, s))
        let quick: PyDict = try Planner.normalizeSettings(Py.dict("mode", "quick"))
        XCTAssertNotEqual(h, try Planner.inputHash(Py.listOf(t), lines, quick))
    }

    // ---- manual adjustment: every change is re-checked from its coordinates
    func testMovedUnitThatOverlapsIsRejected() throws {
        let plan: PyDict = try Py.copyMap(PlannerTest.planTheMixedLoad())
        let p: PyDict = try PlannerTest.placements(plan).get(3)
        p.put("x", try PlannerTest.d(p, "x") + 20.0)
        let checked: PyDict = try Planner.checkPlan(plan)
        XCTAssertFalse(Py.b(checked.get("valid")))
        let codes: JSet<String> = try PlannerTest.codes(checked)
        // the engine's checker and ours both see it
        XCTAssertTrue(codes.contains("overlap") && codes.contains("app_overlap"), PlannerTest.shown(codes))
        let statement: String = try Py.s(PlannerTest.summary(checked).get("result_statement"))
        XCTAssertTrue(statement.jContains("NOT"))
    }

    func testUnitMovedOutsideIsRejected() throws {
        let plan: PyDict = try Py.copyMap(PlannerTest.planTheMixedLoad())
        let rows: JList<PyDict> = try PlannerTest.placements(plan)
        let length: Double = try PlannerTest.d(Py.map(plan.get("truck")), "length_cm")
        rows.get(rows.size() - 1).put("x", length - 1.0)
        let codes: JSet<String> = try PlannerTest.codes(Planner.checkPlan(plan))
        XCTAssertTrue(codes.contains("out_of_bounds") && codes.contains("app_bounds"), PlannerTest.shown(codes))
    }

    func testFloatingUnitIsRejected() throws {
        let plan: PyDict = try Py.copyMap(PlannerTest.planTheMixedLoad())
        let p: PyDict = try PlannerTest.placements(plan).get(0)
        p.put("z", try PlannerTest.d(p, "z") + 15.0)
        XCTAssertTrue(try PlannerTest.codes(Planner.checkPlan(plan)).contains("floating"))
    }

    func testForbiddenTurnIsRejected() throws {
        let plan: PyDict = try Py.copyMap(PlannerTest.planTheMixedLoad())
        let lines: JList<PyDict> = try Py.maps(plan.get("lines"))
        for p in try PlannerTest.placements(plan) {
            if (lines.get(try Py.i(p.get("line"))).get("sku") as? String) == "DRUM" {
                let l: Any? = p.get("l")
                p.put("l", p.get("h"))
                p.put("h", l)
                break
            }
        }
        XCTAssertTrue(try PlannerTest.codes(Planner.checkPlan(plan)).contains("app_orientation"))
    }

    func testRemovedUnitBecomesUnplacedAndPlanStaysValid() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        let plan: PyDict = try Py.copyMap(mixedPlan)
        // PORT: the list of the plan itself, which the Java takes a unit out of (`Py.maps` of the
        // port hands out a new list of the same rows)
        let rows: PyList = try Py.list(plan.get("placements"))
        var top: PyDict = try Py.map(rows.get(0))              // nothing rests on the highest unit
        for p in try Py.maps(rows) {
            let z: Double = try PlannerTest.d(p, "z")
            let topZ: Double = try PlannerTest.d(top, "z")
            if z > topZ {
                top = p
            } else if z == topZ {
                let step: Int = try PlannerTest.long(p.get("step"))
                let topStep: Int = try PlannerTest.long(top.get("step"))
                if step > topStep {
                    top = p
                }
            }
        }
        var at: Int = -1
        for i in 0..<rows.size() {
            if let r = rows.get(i) as? PyDict, r === top {
                at = i
                break
            }
        }
        rows.removeAt(at)
        let checked: PyDict = try Planner.checkPlan(plan)
        XCTAssertTrue(Py.b(checked.get("valid")) && Py.b(checked.get("edited")))
        let before: Int = try PlannerTest.long(PlannerTest.summary(mixedPlan).get("loaded_units"))
        assertEquals(before - 1, try PlannerTest.summary(checked).get("loaded_units"), "loaded_units")
        XCTAssertTrue(PlannerTest.anyWith(try Py.maps(checked.get("unplaced")), "reason", "manual"))
        assertEquals(try PlannerTest.summary(mixedPlan).get("total_units"), try PlannerTest.summary(checked).get("total_units"),
                "total_units")
    }

    func testUnchangedPlanRechecksAsValid() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        let checked: PyDict = try Planner.checkPlan(Py.copyMap(mixedPlan))
        XCTAssertTrue(Py.b(checked.get("valid")))
        let before = PyList()
        let after = PyList()
        for p in try PlannerTest.placements(mixedPlan) {
            before.add(p.get("unit_id"))
        }
        for p in try PlannerTest.placements(checked) {
            after.add(p.get("unit_id"))
        }
        assertEquals(before, after, "unit ids")
    }

    func testReoptimizeKeepsLockedUnitsInPlace() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        let lines: PyList = try Py.list(mixedPlan.get("lines"))
        let keep = PyList()
        let kept = JList<PyDict>()
        for p in try PlannerTest.placements(mixedPlan).subList(0, 25) {
            let r: PyDict = Py.dict()
            for k in JList<String>.of("line", "unit", "x", "y", "z", "l", "w", "h") {
                r.put(k, p.get(k))
            }
            keep.add(r)
            kept.add(r)
        }
        let plan: PyDict = try Planner.planTruck(Py.map(mixedPlan.get("truck")), lines,
                Planner.normalizeSettings(Py.dict("mode", "quick")), nil, 1, nil, "", "", keep, 20240601)
        XCTAssertTrue(Py.b(plan.get("valid")))
        let rows: JList<PyDict> = try PlannerTest.placements(plan)
        for i in 0..<kept.size() {
            let a: PyDict = kept.get(i)
            let b: PyDict = rows.get(i)
            for k in a.keySet() {
                assertEquals(a.get(k), b.get(k), k)
            }
            XCTAssertTrue(Py.b(b.get("locked")))
        }
        let s: PyDict = try PlannerTest.summary(plan)
        let accounted: Int = try PlannerTest.long(s.get("loaded_units")) + PlannerTest.long(s.get("unplaced_units"))
        assertEquals(try PlannerTest.summary(mixedPlan).get("total_units"), accounted, "total_units")
        let ids = JSet<String>()
        for p in rows {
            ids.add(try Py.s(p.get("unit_id")))
        }
        XCTAssertEqual(rows.size(), ids.size())
    }

    func testOrientationsFollowTheLineRules() throws {
        let mixedPlan: PyDict = try PlannerTest.planTheMixedLoad()
        let lines: JList<PyDict> = try Py.maps(mixedPlan.get("lines"))
        var drum: Int = -1
        var box: Int = -1
        for i in 0..<lines.size() {
            if (lines.get(i).get("sku") as? String) == "DRUM" {
                drum = i
            }
            if (lines.get(i).get("sku") as? String) == "BOX-M" {
                box = i
            }
        }
        XCTAssertEqual(1, try Planner.orientations(mixedPlan, drum).size())
        XCTAssertTrue(try Planner.orientations(mixedPlan, box).size() > 2)
    }
}
