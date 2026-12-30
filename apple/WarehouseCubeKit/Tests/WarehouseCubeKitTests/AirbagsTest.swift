import Foundation
import XCTest
@testable import WarehouseCubeKit

/** Airbags from hand-built plans: every rule of `Airbags` with positions that can be checked by eye. */
final class AirbagsTest: XCTestCase {
    private static func unit(_ label: String, _ x: Double, _ y: Double, _ z: Double, _ l: Double, _ w: Double, _ h: Double) -> PyDict {
        return Py.dict("label", label, "placed", true, "x", x, "y", y, "z", z, "l", l, "w", w, "h", h)
    }

    private static func truck(_ width: Double) -> PyDict {
        return Py.dict("id", "t1", "length_cm", 1200.0, "width_cm", width, "height_cm", 260.0, "structures", PyList())
    }

    private static func record(_ width: Double, _ units: PyDict...) -> PyDict {
        let list = PyList()
        for u in units {
            list.add(u)
        }
        return Py.dict("id", "lp-1", "plan", Py.dict("truck", truck(width)), "units", list)
    }

    private static func bags(_ doc: PyDict) throws -> JList<PyDict> {
        return try Py.maps(doc.get("bags"))
    }

    private static func voids(_ doc: PyDict) throws -> JList<PyDict> {
        return try Py.maps(doc.get("voids"))
    }

    private static func between(_ doc: PyDict) throws -> PyList {
        return column(try bags(doc), "between")
    }

    // PORT: helper. Java's `rows.stream().map(b -> b.get(key)).toList()`.
    private static func column(_ rows: JList<PyDict>, _ key: String) -> PyList {
        let out = PyList()
        for b in rows {
            out.add(b.get(key))
        }
        return out
    }

    // PORT: helper. Java's `(Double) v`: null and anything but a float are refused.
    private static func num(_ v: Any?) throws -> Double {
        guard let x = jValue(v) else {
            throw NullPointerException("a value that is needed is null")
        }
        if !(x is Bool), let d = x as? Double {
            return d
        }
        throw ClassCastException("a " + String(describing: type(of: x)) + " is not a float")
    }

    private static func box(_ row: PyDict, _ x: Double, _ y: Double, _ z: Double, _ length: Double, _ width: Double, _ height: Double,
                            file: StaticString = #filePath, line: UInt = #line) {
        assertEquals(Py.listOf(x, y, z, length, width, height),
                Py.listOf(row.get("x"), row.get("y"), row.get("z"), row.get("length"), row.get("width"), row.get("height")), jStr(row),
                file: file, line: line)
    }

    private static func apart(_ a: PyDict, _ b: PyDict, _ at: String, _ size: String) throws -> Bool {
        let a0: Double = try num(a.get(at))
        let aSize: Double = try num(a.get(size))
        let b0: Double = try num(b.get(at))
        if a0 + aSize <= b0 + 0.05 {
            return true
        }
        let bSize: Double = try num(b.get(size))
        return b0 + bSize <= a0 + 0.05
    }

    /**
     * What must hold for every plan: no two bags share space, no bag reaches into a unit that stands on the floor, the bags
     * of a void lie inside it, and the totals are the sums.
     */
    private static func sound(_ record: PyDict, _ doc: PyDict) throws {
        let bags: JList<PyDict> = try AirbagsTest.bags(doc)
        for i in 0..<bags.size() {
            assertEquals("A" + String(i + 1), bags.get(i).get("id"))
            var j: Int = i + 1
            while j < bags.size() {
                let free: Bool = try apart(bags.get(i), bags.get(j), "x", "length") || apart(bags.get(i), bags.get(j), "y", "width")
                XCTAssertTrue(free, jStr(bags.get(i)) + " and " + jStr(bags.get(j)))
                j += 1
            }
            for u in try Py.maps(record.get("units")) {
                if !Py.truthy(u.get("placed")) {
                    continue
                }
                let z: Double = try num(u.get("z"))
                if z > 0 {
                    continue
                }
                let foot: PyDict = Py.dict("x", u.get("x"), "length", u.get("l"), "y", u.get("y"), "width", u.get("w"))
                let free: Bool = try apart(bags.get(i), foot, "x", "length") || apart(bags.get(i), foot, "y", "width")
                XCTAssertTrue(free, jStr(bags.get(i)) + " reaches into " + jStr(u.get("label")))
            }
        }
        var total: Double = 0
        var count: Int = 0
        for v in try voids(doc) {
            var volume: Double = 0
            var n: Int = 0
            for b in bags {
                if jEquals(v.get("id"), b.get("void")) {
                    n += 1
                    let bx: Double = try num(b.get("x"))
                    let by: Double = try num(b.get("y"))
                    let bLength: Double = try num(b.get("length"))
                    let bWidth: Double = try num(b.get("width"))
                    let bHeight: Double = try num(b.get("height"))
                    volume += bLength * bWidth * bHeight / 1e6
                    assertEquals(v.get("side_by_side"), b.get("of"))
                    assertEquals(v.get("gap_cm"), b.get("gap_cm"))
                    let vx: Double = try num(v.get("x"))
                    let vy: Double = try num(v.get("y"))
                    let vLength: Double = try num(v.get("length"))
                    let vWidth: Double = try num(v.get("width"))
                    let starts: Bool = bx >= vx - 0.05 && by >= vy - 0.05
                    let endsX: Bool = bx + bLength <= vx + vLength + 0.05
                    let endsY: Bool = by + bWidth <= vy + vWidth + 0.05
                    XCTAssertTrue(starts && endsX && endsY, jStr(b) + " in " + jStr(v))
                }
            }
            assertEquals(n, v.get("bags"))
            let voidVolume: Double = try num(v.get("volume_m3"))
            XCTAssertEqual(volume, voidVolume, accuracy: 0.0002)
            total += volume
            count += n
        }
        assertEquals(count, doc.get("count"))
        assertEquals(bags.size(), doc.get("count"))
        let docVolume: Double = try num(doc.get("volume_m3"))
        XCTAssertEqual(total, docVolume, accuracy: 0.0002)
    }

    private static func airbags(_ record: PyDict) throws -> PyDict {
        let doc: PyDict = try Airbags.of(record, nil, nil)
        try sound(record, doc)
        return doc
    }

    func testALoadWithoutGapsHasNoAirbags() throws {
        let doc = try AirbagsTest.airbags(AirbagsTest.record(240, AirbagsTest.unit("A", 0, 0, 0, 120, 120, 150),
                AirbagsTest.unit("B", 0, 120, 0, 120, 120, 150),
                AirbagsTest.unit("C", 120, 0, 0, 120, 120, 150), AirbagsTest.unit("D", 120, 120, 0, 120, 120, 150)))
        assertEquals(0, doc.get("count"))
        assertEquals(0.0, doc.get("volume_m3"))
        XCTAssertTrue(try AirbagsTest.bags(doc).isEmpty())
        XCTAssertTrue(try AirbagsTest.voids(doc).isEmpty())
        assertEquals(Py.dict("min_gap_cm", 10.0, "max_gap_cm", 45.0), doc.get("options"))
        XCTAssertFalse(doc.containsKey("too_wide"))
    }

    func testASmallGapIsLeftAlone() throws {
        // 5 cm between the two and 5 cm to the right wall: below the 10 cm from which a gap counts
        let doc = try AirbagsTest.airbags(AirbagsTest.record(240, AirbagsTest.unit("A", 0, 0, 0, 120, 115, 150),
                AirbagsTest.unit("B", 0, 120, 0, 120, 115, 150)))
        assertEquals(0, doc.get("count"))
        XCTAssertTrue(try AirbagsTest.voids(doc).isEmpty())
    }

    func testAGapAtASideWall() throws {
        let doc = try AirbagsTest.airbags(AirbagsTest.record(240, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 150),
                AirbagsTest.unit("B", 0, 100, 0, 120, 120, 150)))
        assertEquals(1, doc.get("count"))
        let bag: PyDict = try AirbagsTest.bags(doc).get(0)
        assertEquals("A1", bag.get("id"))
        assertEquals("V1", bag.get("void"))
        assertEquals(1, bag.get("of"))
        AirbagsTest.box(bag, 0.0, 220.0, 0.0, 120.0, 20.0, 150.0)
        assertEquals(20.0, bag.get("gap_cm"))
        assertEquals("width", bag.get("across"))
        assertEquals(Py.listOf("B", "right wall"), bag.get("between"))
        assertEquals(0.36, bag.get("volume_m3"))
        assertEquals(0.36, doc.get("volume_m3"))
        let v: PyDict = try AirbagsTest.voids(doc).get(0)
        assertEquals("V1", v.get("id"))
        AirbagsTest.box(v, 0.0, 220.0, 0.0, 120.0, 20.0, 150.0)
        assertEquals(1, v.get("side_by_side"))
        assertEquals(1, v.get("bags"))
        assertEquals(0.36, v.get("volume_m3"))

        let left = try AirbagsTest.airbags(AirbagsTest.record(240, AirbagsTest.unit("A", 0, 20, 0, 120, 100, 150),
                AirbagsTest.unit("B", 0, 120, 0, 120, 120, 150)))
        assertEquals(1, left.get("count"))
        let leftBag: PyDict = try AirbagsTest.bags(left).get(0)
        assertEquals(Py.listOf("left wall", "A"), leftBag.get("between"))
        AirbagsTest.box(leftBag, 0.0, 0.0, 0.0, 120.0, 20.0, 150.0)
    }

    func testAGapBetweenTwoPalletsAcrossTheWidth() throws {
        let doc = try AirbagsTest.airbags(AirbagsTest.record(230, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 150),
                AirbagsTest.unit("B", 0, 130, 0, 120, 100, 180)))
        assertEquals(1, doc.get("count"))
        let bag: PyDict = try AirbagsTest.bags(doc).get(0)
        AirbagsTest.box(bag, 0.0, 100.0, 0.0, 120.0, 30.0, 150.0)
        assertEquals(30.0, bag.get("gap_cm"))
        assertEquals("width", bag.get("across"))
        assertEquals(Py.listOf("A", "B"), bag.get("between"))
        assertEquals(0.54, bag.get("volume_m3"), "120 x 30 x the lower of the two heights")
    }

    func testAGapBetweenTwoRowsAlongTheLength() throws {
        let doc = try AirbagsTest.airbags(AirbagsTest.record(240, AirbagsTest.unit("A", 0, 0, 0, 120, 240, 150),
                AirbagsTest.unit("B", 140, 0, 0, 120, 240, 120)))
        assertEquals(1, doc.get("count"))
        let bag: PyDict = try AirbagsTest.bags(doc).get(0)
        AirbagsTest.box(bag, 120.0, 0.0, 0.0, 20.0, 240.0, 120.0)
        assertEquals(20.0, bag.get("gap_cm"))
        assertEquals("length", bag.get("across"))
        assertEquals(Py.listOf("A", "B"), bag.get("between"))
        assertEquals(0.576, bag.get("volume_m3"))
    }

    func testAGapAtTheFrontWall() throws {
        let doc = try AirbagsTest.airbags(AirbagsTest.record(240, AirbagsTest.unit("A", 15, 0, 0, 120, 240, 150)))
        assertEquals(1, doc.get("count"))
        let bag: PyDict = try AirbagsTest.bags(doc).get(0)
        assertEquals(Py.listOf("front wall", "A"), bag.get("between"))
        assertEquals("length", bag.get("across"))
        AirbagsTest.box(bag, 0.0, 0.0, 0.0, 15.0, 240.0, 150.0)
    }

    func testAGapWiderThanOneBagGetsSeveralSideBySide() throws {
        // 60 cm: two bags of 30 cm
        let doc = try AirbagsTest.airbags(AirbagsTest.record(260, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 150),
                AirbagsTest.unit("B", 0, 160, 0, 120, 100, 150)))
        assertEquals(2, doc.get("count"))
        AirbagsTest.box(try AirbagsTest.bags(doc).get(0), 0.0, 100.0, 0.0, 120.0, 30.0, 150.0)
        AirbagsTest.box(try AirbagsTest.bags(doc).get(1), 0.0, 130.0, 0.0, 120.0, 30.0, 150.0)
        for bag in try AirbagsTest.bags(doc) {
            assertEquals(2, bag.get("of"))
            assertEquals("V1", bag.get("void"))
            assertEquals(60.0, bag.get("gap_cm"))
            assertEquals(Py.listOf("A", "B"), bag.get("between"))
        }
        let v: PyDict = try AirbagsTest.voids(doc).get(0)
        AirbagsTest.box(v, 0.0, 100.0, 0.0, 120.0, 60.0, 150.0)
        assertEquals(2, v.get("side_by_side"))
        assertEquals(2, v.get("bags"))
        assertEquals(1.08, v.get("volume_m3"))
        assertEquals(1.08, doc.get("volume_m3"), "the bags fill the whole void")

        // 180 cm: four bags of 45 cm; 181 cm would take five
        let large = try AirbagsTest.airbags(AirbagsTest.record(300, AirbagsTest.unit("A", 0, 0, 0, 120, 60, 150),
                AirbagsTest.unit("B", 0, 240, 0, 120, 60, 150)))
        assertEquals(4, large.get("count"))
        assertEquals(4, try AirbagsTest.voids(large).get(0).get("side_by_side"))
        assertEquals(Py.listOf(60.0, 105.0, 150.0, 195.0), AirbagsTest.column(try AirbagsTest.bags(large), "y"))
        let five = try AirbagsTest.airbags(AirbagsTest.record(301, AirbagsTest.unit("A", 0, 0, 0, 120, 60, 150),
                AirbagsTest.unit("B", 0, 241, 0, 120, 60, 150)))
        assertEquals(5, five.get("count"))
    }

    func testTheLimitsBelongToTheRange() throws {
        // exactly 10 cm gets an airbag, and exactly 45 cm is still one airbag
        let doc = try AirbagsTest.airbags(AirbagsTest.record(255, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 150),
                AirbagsTest.unit("B", 0, 110, 0, 120, 100, 150)))
        assertEquals(Py.listOf(10.0, 45.0), AirbagsTest.column(try AirbagsTest.bags(doc), "gap_cm"))
        assertEquals(Py.listOf(1, 1), AirbagsTest.column(try AirbagsTest.bags(doc), "of"))
    }

    func testAThirdUnitInBetweenMakesTwoGaps() throws {
        let doc = try AirbagsTest.airbags(AirbagsTest.record(210, AirbagsTest.unit("A", 0, 0, 0, 120, 60, 150),
                AirbagsTest.unit("C", 0, 75, 0, 120, 60, 150),
                AirbagsTest.unit("B", 0, 150, 0, 120, 60, 150)))
        assertEquals(2, doc.get("count"))
        assertEquals(Py.listOf(Py.listOf("A", "C"), Py.listOf("C", "B")), try AirbagsTest.between(doc))
    }

    func testAThirdUnitInPartOfTheVoidLeavesTheRestOfIt() throws {
        // C covers the first 50 cm of the 120 cm the faces of A and B share
        let doc = try AirbagsTest.airbags(AirbagsTest.record(210, AirbagsTest.unit("A", 0, 0, 0, 120, 60, 150),
                AirbagsTest.unit("C", 0, 75, 0, 50, 60, 150),
                AirbagsTest.unit("B", 0, 150, 0, 120, 60, 150)))
        assertEquals(Py.listOf(Py.listOf("A", "C"), Py.listOf("C", "B"), Py.listOf("A", "B"), Py.listOf("A", "B")),
                try AirbagsTest.between(doc))
        let bags: JList<PyDict> = try AirbagsTest.bags(doc)
        AirbagsTest.box(bags.get(0), 0.0, 60.0, 0.0, 50.0, 15.0, 150.0)
        AirbagsTest.box(bags.get(1), 0.0, 135.0, 0.0, 50.0, 15.0, 150.0)
        // behind C the gap between A and B is 90 cm: two bags of 45
        AirbagsTest.box(bags.get(2), 50.0, 60.0, 0.0, 70.0, 45.0, 150.0)
        AirbagsTest.box(bags.get(3), 50.0, 105.0, 0.0, 70.0, 45.0, 150.0)
        XCTAssertEqual(3, try AirbagsTest.voids(doc).size())
    }

    func testEmptyFloorThatIsNoGapBetweenTwoFacesIsFoundToo() throws {
        // A at the left in front, B at the right further back: an S of empty floor between and around them
        let record = AirbagsTest.record(220, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 150), AirbagsTest.unit("B", 80, 120, 0, 120, 100, 150))
        let doc = try AirbagsTest.airbags(record)
        let voids: JList<PyDict> = try AirbagsTest.voids(doc)
        let bags: JList<PyDict> = try AirbagsTest.bags(doc)
        XCTAssertEqual(3, voids.size())
        // in front of B, from the front wall: 80 cm, two bags along the length
        AirbagsTest.box(voids.get(0), 0.0, 100.0, 0.0, 80.0, 120.0, 150.0)
        assertEquals("length", voids.get(0).get("across"))
        assertEquals(Py.listOf("front wall", "B"), bags.get(0).get("between"))
        AirbagsTest.box(bags.get(0), 0.0, 100.0, 0.0, 40.0, 120.0, 150.0)
        AirbagsTest.box(bags.get(1), 40.0, 100.0, 0.0, 40.0, 120.0, 150.0)
        // the 20 cm between A and B where they pass each other
        AirbagsTest.box(bags.get(2), 80.0, 100.0, 0.0, 40.0, 20.0, 150.0)
        assertEquals(Py.listOf("A", "B"), bags.get(2).get("between"))
        // behind A, beside B: nothing stands behind it, so three bags across the width from the left wall to B
        AirbagsTest.box(voids.get(2), 120.0, 0.0, 0.0, 80.0, 120.0, 150.0)
        assertEquals("width", voids.get(2).get("across"))
        assertEquals(3, voids.get(2).get("side_by_side"))
        assertEquals(Py.listOf("left wall", "B"), bags.get(3).get("between"))
        assertEquals(6, doc.get("count"))
        // all the empty floor inside the load is covered: 220 x 200 less the two footprints
        var floor: Double = 0
        for v in voids {
            let length: Double = try AirbagsTest.num(v.get("length"))
            let width: Double = try AirbagsTest.num(v.get("width"))
            floor += length * width
        }
        let wanted: Double = 220.0 * 200.0 - 2.0 * 120.0 * 100.0
        XCTAssertEqual(wanted, floor, accuracy: 1e-6)
    }

    func testAHoleInTheMiddleOfTheLoadIsFilled() throws {
        // freight all around a hole of 120 by 120 cm
        let record = AirbagsTest.record(240, AirbagsTest.unit("F", 0, 0, 0, 100, 240, 100), AirbagsTest.unit("L", 100, 0, 0, 120, 60, 110),
                AirbagsTest.unit("R", 100, 180, 0, 120, 60, 130), AirbagsTest.unit("K", 220, 0, 0, 100, 240, 100))
        let doc = try AirbagsTest.airbags(record)
        XCTAssertEqual(1, try AirbagsTest.voids(doc).size())
        let v: PyDict = try AirbagsTest.voids(doc).get(0)
        AirbagsTest.box(v, 100.0, 60.0, 0.0, 120.0, 120.0, 110.0)
        assertEquals(120.0, v.get("gap_cm"))
        assertEquals(3, v.get("side_by_side"))
        assertEquals(3, doc.get("count"))
        assertEquals(Py.listOf(60.0, 100.0, 140.0), AirbagsTest.column(try AirbagsTest.bags(doc), "y"))
        for bag in try AirbagsTest.bags(doc) {
            assertEquals(Py.listOf("L", "R"), bag.get("between"))
            assertEquals(110.0, bag.get("height"), "as high as the lower of the two it presses against")
            assertEquals(40.0, bag.get("width"))
        }
        assertEquals(1.584, doc.get("volume_m3"))
    }

    func testALongVoidIsDividedWhereItsNeighboursChange() throws {
        // a 30 cm lane along the right wall past three units of different height
        let doc = try AirbagsTest.airbags(AirbagsTest.record(240, AirbagsTest.unit("A", 0, 0, 0, 120, 210, 150),
                AirbagsTest.unit("B", 120, 0, 0, 120, 210, 100),
                AirbagsTest.unit("C", 240, 0, 0, 120, 210, 180)))
        XCTAssertEqual(1, try AirbagsTest.voids(doc).size())
        assertEquals(3, doc.get("count"))
        assertEquals(Py.listOf(Py.listOf("A", "right wall"), Py.listOf("B", "right wall"), Py.listOf("C", "right wall")),
                try AirbagsTest.between(doc))
        let bags: JList<PyDict> = try AirbagsTest.bags(doc)
        assertEquals(Py.listOf(150.0, 100.0, 180.0), AirbagsTest.column(bags, "height"))
        assertEquals(Py.listOf(0.0, 120.0, 240.0), AirbagsTest.column(bags, "x"))
        assertEquals(180.0, try AirbagsTest.voids(doc).get(0).get("height"))
    }

    func testAVeryLowUnitHoldsNoBag() throws {
        // A is 20 cm high: the bag beside B is as high as B
        let low = try AirbagsTest.airbags(AirbagsTest.record(220, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 20),
                AirbagsTest.unit("B", 0, 120, 0, 120, 100, 150)))
        assertEquals(1, low.get("count"))
        let bag: PyDict = try AirbagsTest.bags(low).get(0)
        assertEquals(150.0, bag.get("height"))
        assertEquals(Py.listOf("empty floor", "B"), bag.get("between"))
    }

    func testAStackIsOneColumn() throws {
        let upper = AirbagsTest.unit("A2", 0, 0, 100, 120, 100, 80)
        upper.put("on", "A")
        let doc = try AirbagsTest.airbags(AirbagsTest.record(220, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 100), upper,
                AirbagsTest.unit("B", 0, 120, 0, 120, 100, 150)))
        assertEquals(1, doc.get("count"), "one bag beside the stack, not one per level")
        let bag: PyDict = try AirbagsTest.bags(doc).get(0)
        assertEquals(Py.listOf("A + A2", "B"), bag.get("between"))
        AirbagsTest.box(bag, 0.0, 100.0, 0.0, 120.0, 20.0, 150.0)

        // two stacks side by side: the bag is as high as the lower stack
        let upperB = AirbagsTest.unit("B2", 0, 120, 100, 120, 100, 60)
        let two = try AirbagsTest.airbags(AirbagsTest.record(220, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 100), upper,
                AirbagsTest.unit("B", 0, 120, 0, 120, 100, 100), upperB))
        assertEquals(1, two.get("count"))
        let twoBag: PyDict = try AirbagsTest.bags(two).get(0)
        assertEquals(160.0, twoBag.get("height"))
        assertEquals(Py.listOf("A + A2", "B + B2"), twoBag.get("between"))
    }

    func testABagEndsBelowFreightThatReachesOverTheVoid() throws {
        // the piece on A is wider than A and reaches 15 cm out over the 20 cm between A and B
        let record = AirbagsTest.record(220, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 100), AirbagsTest.unit("A2", 0, 0, 100, 120, 115, 80),
                AirbagsTest.unit("B", 0, 120, 0, 120, 100, 200))
        let doc = try AirbagsTest.airbags(record)
        assertEquals(1, doc.get("count"))
        AirbagsTest.box(try AirbagsTest.bags(doc).get(0), 0.0, 100.0, 0.0, 120.0, 20.0, 100.0)
        assertEquals(0.24, doc.get("volume_m3"))
        // so low over the floor that no bag fits below it: none, and no void either
        let low = try AirbagsTest.airbags(AirbagsTest.record(220, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 20),
                AirbagsTest.unit("A2", 0, 0, 20, 120, 115, 160), AirbagsTest.unit("B", 0, 120, 0, 120, 100, 200)))
        assertEquals(0, low.get("count"))
        XCTAssertTrue(try AirbagsTest.voids(low).isEmpty())
    }

    func testSeveralPiecesOnOneBaseBelongToItsColumn() throws {
        // two pieces side by side on A and a third on top of one of them; B stands 20 cm beside the column
        let doc = try AirbagsTest.airbags(AirbagsTest.record(220, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 60),
                AirbagsTest.unit("P1", 0, 0, 60, 60, 100, 50),
                AirbagsTest.unit("P2", 60, 0, 60, 60, 100, 40), AirbagsTest.unit("P3", 0, 0, 110, 60, 100, 30),
                AirbagsTest.unit("B", 0, 120, 0, 120, 100, 200)))
        assertEquals(1, doc.get("count"), "the pieces are no units of their own with gaps between them")
        let bag: PyDict = try AirbagsTest.bags(doc).get(0)
        assertEquals(Py.listOf("A + 3 more", "B"), bag.get("between"))
        AirbagsTest.box(bag, 0.0, 100.0, 0.0, 120.0, 20.0, 140.0)
    }

    func testATurnedUnitCountsWithTheSizesItHasInTheTrailer() throws {
        // a 120 x 100 pallet turned a quarter: the record holds it as 100 long and 120 wide
        let turned = AirbagsTest.unit("B", 0, 100, 0, 100, 120, 150)
        turned.put("rotated", true)
        let doc = try AirbagsTest.airbags(AirbagsTest.record(240, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 150), turned))
        assertEquals(1, doc.get("count"))
        let bag: PyDict = try AirbagsTest.bags(doc).get(0)
        AirbagsTest.box(bag, 0.0, 220.0, 0.0, 100.0, 20.0, 150.0)
        assertEquals(Py.listOf("B", "right wall"), bag.get("between"))
    }

    func testTheFreeLengthBehindTheLoadIsNoGap() throws {
        // 1,080 cm of trailer behind the only row, and 20 cm behind A where B reaches further back
        let doc = try AirbagsTest.airbags(AirbagsTest.record(240, AirbagsTest.unit("A", 0, 0, 0, 100, 120, 150),
                AirbagsTest.unit("B", 0, 120, 0, 120, 120, 150)))
        assertEquals(0, doc.get("count"))
        XCTAssertTrue(try AirbagsTest.voids(doc).isEmpty())
    }

    func testBesideTheLastUnitTheBagsGoAcrossTheWidth() throws {
        // one pallet in the last row: nothing stands behind the floor beside it, so the bags press between it and the wall
        let doc = try AirbagsTest.airbags(AirbagsTest.record(240, AirbagsTest.unit("A", 0, 0, 0, 120, 240, 150),
                AirbagsTest.unit("B", 120, 0, 0, 120, 150, 150)))
        XCTAssertEqual(1, try AirbagsTest.voids(doc).size())
        assertEquals("width", try AirbagsTest.voids(doc).get(0).get("across"))
        assertEquals(2, doc.get("count"))
        let bag: PyDict = try AirbagsTest.bags(doc).get(0)
        assertEquals(Py.listOf("B", "right wall"), bag.get("between"))
        AirbagsTest.box(bag, 120.0, 150.0, 0.0, 120.0, 45.0, 150.0)
    }

    func testUnitsWithoutAPositionAreLeftOut() throws {
        let unplaced: PyDict = Py.dict("label", "X", "placed", false, "x", nil, "y", nil)
        let doc = try Airbags.of(AirbagsTest.record(240, AirbagsTest.unit("A", 0, 0, 0, 120, 120, 150),
                AirbagsTest.unit("B", 0, 120, 0, 120, 120, 150), unplaced), nil, nil)
        assertEquals(0, doc.get("count"))
        let empty = try Airbags.of(Py.dict("id", "lp-0"), nil, nil)
        assertEquals(0, empty.get("count"), "a record without units has no airbags")
    }

    func testAStructureOfTheTruckTakesItsFloor() throws {
        let truck = AirbagsTest.truck(240)
        let structure = PyDict()
        structure.put("name", "Wheel well")
        structure.put("kind", "obstacle")
        structure.put("x_cm", 0.0)
        structure.put("y_cm", 220.0)
        structure.put("z_cm", 0.0)
        structure.put("length_cm", 60.0)
        structure.put("width_cm", 20.0)
        structure.put("height_cm", 40.0)
        try Py.list(truck.get("structures")).add(structure)
        let record = AirbagsTest.record(240, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 150), AirbagsTest.unit("B", 0, 100, 0, 120, 120, 150))
        let doc = try Airbags.of(record, truck, nil)
        assertEquals(1, doc.get("count"))
        AirbagsTest.box(try AirbagsTest.bags(doc).get(0), 60.0, 220.0, 0.0, 60.0, 20.0, 150.0)
        // the truck kept in the plan has no structure: the whole lane gets the bag
        let plain = try Airbags.of(record, nil, nil)
        assertEquals(120.0, try AirbagsTest.bags(plain).get(0).get("length"))
    }

    func testTheOrderIsFrontToBackThenLeftToRight() throws {
        let doc = try AirbagsTest.airbags(AirbagsTest.record(240,
                AirbagsTest.unit("D", 140, 120, 0, 120, 100, 100), AirbagsTest.unit("C", 140, 0, 0, 120, 120, 100),
                AirbagsTest.unit("B", 0, 130, 0, 120, 110, 150), AirbagsTest.unit("A", 0, 0, 0, 120, 100, 150)))
        let voids: JList<PyDict> = try AirbagsTest.voids(doc)
        let bags: JList<PyDict> = try AirbagsTest.bags(doc)
        // row 1: A | 30 | B ; 20 cm behind it row 2: C D | 20 | right wall
        assertEquals(Py.listOf("V1", "V2", "V3"), AirbagsTest.column(voids, "id"))
        assertEquals(Py.listOf(0.0, 120.0, 140.0), AirbagsTest.column(voids, "x"))
        assertEquals(Py.listOf(Py.listOf("A", "B"), Py.listOf("A", "C"), Py.listOf("empty floor", "C"), Py.listOf("B", "D"),
                Py.listOf("D", "right wall")), try AirbagsTest.between(doc))
        assertEquals(Py.listOf("V1", "V2", "V2", "V2", "V3"), AirbagsTest.column(bags, "void"))
        // between the rows the lane is divided where the neighbours change; behind the gap of row 1 nothing stands in front
        assertEquals(Py.listOf(100.0, 30.0, 110.0), AirbagsTest.column(bags.subList(1, 4), "width"))
        assertEquals(Py.listOf(150.0, 100.0, 100.0, 100.0, 100.0), AirbagsTest.column(bags, "height"))
    }

    func testTheRangeCanBeChosen() throws {
        let record = AirbagsTest.record(260, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 150), AirbagsTest.unit("B", 0, 160, 0, 120, 100, 150))
        let wider = try Airbags.of(record, nil, Py.dict("max_gap_cm", 60))
        assertEquals(1, wider.get("count"))
        assertEquals(Py.dict("min_gap_cm", 10.0, "max_gap_cm", 60.0), wider.get("options"))
        let thin = try Airbags.of(record, nil, Py.dict("max_gap_cm", 20.0))
        assertEquals(3, thin.get("count"))
        assertEquals(wider.get("volume_m3"), thin.get("volume_m3"), "the same void, whatever the thickness of a bag")
        let coarse = try Airbags.of(record, nil, Py.dict("min_gap_cm", 70.0, "max_gap_cm", 90.0))
        assertEquals(0, coarse.get("count"), "below the smallest gap there is nothing")
        XCTAssertTrue(try AirbagsTest.voids(coarse).isEmpty())
    }

    func testOptionsThatAreNoRangeAreRefused() throws {
        let record = AirbagsTest.record(240, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 150))
        XCTAssertThrowsError(try Airbags.of(record, nil, Py.dict("min_gap_cm", 0))) { e in
            XCTAssertTrue(e is IllegalArgumentException)
            XCTAssertEqual("The smallest gap that gets an airbag must be a length greater than 0.", jMessage(e))
        }
        XCTAssertThrowsError(try Airbags.of(record, nil, Py.dict("max_gap_cm", "wide"))) { e in
            XCTAssertTrue(e is IllegalArgumentException)
            XCTAssertEqual("The largest gap one airbag fills must be a length greater than 0.", jMessage(e))
        }
        XCTAssertThrowsError(try Airbags.of(record, nil, Py.dict("min_gap_cm", 30.0, "max_gap_cm", 20.0))) { e in
            XCTAssertTrue(e is IllegalArgumentException)
            XCTAssertEqual("The largest gap one airbag fills must not be smaller than the smallest gap that gets an airbag.", jMessage(e))
        }
        XCTAssertThrowsError(try Airbags.of(record, nil, Py.dict("min_gap_cm", Double.nan))) { e in
            XCTAssertTrue(e is IllegalArgumentException)
        }
        XCTAssertThrowsError(try Airbags.of(record, nil, Py.dict("min_gap_cm", true))) { e in
            XCTAssertTrue(e is IllegalArgumentException)
        }
    }

    func testThePlanIsNotChanged() throws {
        let record = AirbagsTest.record(230, AirbagsTest.unit("A", 0, 0, 0, 120, 100, 150), AirbagsTest.unit("B", 0, 130, 0, 120, 100, 180))
        let before: Any? = Py.deepCopy(record)
        let first = try Airbags.of(record, nil, nil)
        assertEquals(before, record)
        let second = try Airbags.of(record, nil, nil)
        assertEquals(first, second, "the same plan gives the same airbags")
    }
}
