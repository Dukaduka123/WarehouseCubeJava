import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The helpers against reference values produced by the original application's runtime. */
final class FoundationTests: XCTestCase {
    private func golden() throws -> PyDict {
        return try Golden.loadMap("util/foundation.json")
    }

    func testNumbersAreWrittenAndRoundedAsInTheReference() throws {
        var rows = 0
        for rowObject in try Py.list(try golden().get("floats")) {
            let row = try Py.list(rowObject)
            let name = try Py.s(row.get(0))
            let x = try jParseDouble(name)
            assertEquals(row.get(1), Py.repr(x), "repr of " + name)
            let shown = try Py.s(row.get(1))
            assertEquals(try Py.f(row.get(2)), Py.round(x, 2), "round 2 of " + shown)
            assertEquals(try Py.f(row.get(3)), Py.round(x, 4), "round 4 of " + shown)
            assertEquals(row.get(4), Py.fixed(x, 2), ".2f of " + shown)
            assertEquals(row.get(5), Py.grouped(x, 1), ",.1f of " + shown)
            assertEquals(row.get(6), Py.general(x), "g of " + shown)
            if row.get(7) != nil {
                assertEquals(try Py.i(row.get(7)), try Py.round(x), "round of " + shown)
            }
            rows += 1
        }
        XCTAssertGreaterThan(rows, 20)
    }

    func testJsonIsWrittenAsInTheReference() throws {
        let forms = try Py.list(try golden().get("json"))
        let doc = try Json.loads(try Py.s(forms.get(0)))
        assertEquals(forms.get(0), try Json.dumps(doc))
        assertEquals(forms.get(1), try Json.dumps(doc, Json.style().indent(1)))
        assertEquals(forms.get(2), try Json.dumps(doc, Json.style().compact()))
        assertEquals(forms.get(3), try Json.dumps(doc, Json.style().sortKeys()))
    }

    func testTheRandomGeneratorRepeatsTheReferenceSequences() throws {
        for e in try Py.map(try golden().get("random")).entrySet() {
            let r = PyRandom(try jParseLong(e.key))
            let want = try Py.map(e.value)
            for hex in try Py.list(want.get("random")) {
                assertEquals(try jParseDouble(try Py.s(hex)), r.random(), "seed " + e.key)
            }
            assertEquals(want.get("shuffle57"), try shuffled(r, 57), "seed " + e.key)
            assertEquals(want.get("shuffle7"), try shuffled(r, 7), "seed " + e.key)
            for v in try Py.list(want.get("randint")) {
                assertEquals(try Py.i(v), try r.randInt(3, 900), "seed " + e.key)
            }
        }
    }

    func testFloatFloorDivisionAndRemainderMatchTheReference() throws {
        for rowObject in try Py.list(try Golden.load("util/floordiv.json")) {
            let row = try Py.list(rowObject)
            let a = try jParseDouble(try Py.s(row.get(0)))
            let b = try jParseDouble(try Py.s(row.get(1)))
            let what = try Py.s(row.get(0)) + " and " + (try Py.s(row.get(1)))
            assertEquals(try jParseDouble(try Py.s(row.get(2))), Py.floorDiv(a, b), "floor division of " + what)
            assertEquals(try jParseDouble(try Py.s(row.get(3))), Py.mod(a, b), "remainder of " + what)
        }
    }

    private func shuffled(_ r: PyRandom, _ n: Int) throws -> PyList {
        let order = PyList()
        for i in 0..<n {
            order.add(i)
        }
        try r.shuffle(order)
        return order
    }

    // ------------------------------------------------------------------ what Java does, kept in Swift

    func testCollectionsBehaveAsInJava() throws {
        let m = PyDict()
        m.put("b", 1)
        m.put("a", 2.5)
        m.put("c", nil)
        m.put("b", 3)
        XCTAssertEqual(m.keySet(), ["b", "a", "c"])
        XCTAssertTrue(m.containsKey("c"))
        XCTAssertNil(m.get("c"))
        m.remove("a")
        m.put("a", "x")
        XCTAssertEqual(m.keySet(), ["b", "c", "a"])
        let shared = m
        shared.put("d", true)
        XCTAssertEqual(m.size(), 4)
        XCTAssertEqual(try Json.dumps(m), "{\"b\": 3, \"c\": null, \"a\": \"x\", \"d\": true}")

        let optional: Int? = 7
        let empty: String? = nil
        let l = Py.listOf(optional, empty, 2.0)
        XCTAssertEqual(try Json.dumps(l), "[7, null, 2.0]")
        XCTAssertTrue(jEquals(l, Py.listOf(7, nil, 2.0)))
        XCTAssertFalse(jEquals(Py.listOf(1), Py.listOf(1.0)))
        XCTAssertTrue(Py.eq(Py.listOf(1), Py.listOf(1.0)))

        let words = JList<String>.of("pear", "fig", "apple", "kiwi")
        words.sort { x, y in jCompare(x.jLength(), y.jLength()) }
        XCTAssertEqual(words.a, ["fig", "pear", "kiwi", "apple"])

        var many: [Int] = []
        for i in 0..<200 {
            many.append((i * 37) % 50)
        }
        var pairs = many.enumerated().map { ($0.element, $0.offset) }
        jSort(&pairs) { x, y in jCompare(x.0, y.0) }
        for i in 1..<pairs.count {
            XCTAssertTrue(pairs[i - 1].0 < pairs[i].0 || (pairs[i - 1].0 == pairs[i].0 && pairs[i - 1].1 < pairs[i].1))
        }

        let set = JSet<String>()
        set.add("z")
        set.add("a")
        set.add("z")
        XCTAssertEqual(set.items(), ["z", "a"])
        let tree = JTreeMap<Int, String>()
        tree.put(5, "five")
        tree.put(1, "one")
        tree.put(3, "three")
        XCTAssertEqual(tree.keySet(), [1, 3, 5])
        XCTAssertEqual(tree.floorKey(4), 3)
        XCTAssertEqual(tree.ceilingKey(4), 5)
    }

    func testNumbersAndTextBehaveAsInJava() throws {
        XCTAssertEqual(jStr(1.0), "1.0")
        XCTAssertEqual(jStr(0.001), "0.001")
        XCTAssertEqual(jStr(0.0001), "1.0E-4")
        XCTAssertEqual(jStr(1.2345e10), "1.2345E10")
        XCTAssertEqual(jStr(9999999.0), "9999999.0")
        XCTAssertEqual(jStr(1.0e7), "1.0E7")
        XCTAssertEqual(jStr(-0.0), "-0.0")
        XCTAssertEqual(jStr(100.0), "100.0")
        XCTAssertEqual(jFixed(0.125, 2), "0.13")
        XCTAssertEqual(jFixed(2.5, 0), "3")
        XCTAssertEqual(jFixed(-1.005, 2), "-1.01")
        XCTAssertEqual(jFixed(1234.5, 1), "1234.5")
        XCTAssertEqual(jFixed(0.0, 2), "0.00")
        XCTAssertEqual(Py.fixed(0.125, 2), "0.12")
        XCTAssertEqual(Py.fixed(1.005, 2), "1.00")
        XCTAssertEqual(Py.round(2.675, 2), 2.67)
        XCTAssertEqual(Py.round(-2.5, 0), -2.0)
        XCTAssertEqual(Py.round(1234.5, -1), 1230.0)
        XCTAssertEqual(Py.grouped(1234567), "1,234,567")
        XCTAssertEqual(Py.grouped(-999), "-999")
        XCTAssertEqual(jRound(2.5), 3)
        XCTAssertEqual(jRound(-2.5), -2)
        XCTAssertEqual(jRound(0.49999999999999994), 0)
        XCTAssertEqual(jInt(-3.9), -3)
        XCTAssertEqual(jFloorMod(-7, 3), 2)
        XCTAssertEqual(jFloorDiv(-7, 3), -3)
        XCTAssertEqual("a,b,,c,,".jSplit(",").a, ["a", "b", "", "c"])
        XCTAssertEqual("  x y\t".jTrim(), "x y")
        XCTAssertEqual("héllo".jSubstring(1, 3), "él")
        XCTAssertEqual("abcabc".jIndexOf("c", 3), 5)
        XCTAssertEqual("abc".jHashCode(), 96354)
        XCTAssertEqual(try jParseInt("-42"), -42)
        XCTAssertThrowsError(try jParseInt("4x"))
        XCTAssertEqual(try jParseDouble(" 1e3 "), 1000.0)
        XCTAssertThrowsError(try jParseDouble("abc"))
        XCTAssertTrue("AB-12".jMatches("[A-Z]+-\\d+"))
        XCTAssertFalse("AB-12x".jMatches("[A-Z]+-\\d+"))
        XCTAssertEqual("a1b22c".jReplaceAll("\\d+", "#"), "a#b#c")
        let found = JPattern.compile("(\\d+)x(\\d+)").matcher("box 12x34 and 5x6")
        XCTAssertTrue(found.find())
        XCTAssertEqual(found.group(2), "34")
        XCTAssertTrue(found.find())
        XCTAssertEqual(found.group(1), "5")
        XCTAssertFalse(found.find())
    }

    func testLowerCaseKnowsTheFinalSigma() {
        XCTAssertEqual("STRASSE \u{1E9E} \u{3A3}\u{39F}\u{3A3}".jToLowerCase(), "strasse \u{DF} \u{3C3}\u{3BF}\u{3C2}")
        XCTAssertEqual("\u{3A3}".jToLowerCase(), "\u{3C3}")
        XCTAssertEqual("A\u{3A3}. \u{3A3}A".jToLowerCase(), "a\u{3C2}. \u{3C3}a")
        XCTAssertEqual("\u{130}X".jToLowerCase(), "i\u{307}x")
    }

    func testDigestsAndSmallHelpersBehaveAsInJava() throws {
        XCTAssertEqual(jHexText(jSha1(jUtf8("abc"))), "a9993e364706816aba3e25717850c26c9cd0d89d")
        XCTAssertEqual(jHexText(jSha1(jUtf8(""))), "da39a3ee5e6b4b0d3255bfef95601890afd80709")
        XCTAssertEqual(jHexText(jSha1([UInt8](repeating: 97, count: 1000))), "291e9a6c66994949b57ba5e650361e98fc36b1ba")
        XCTAssertEqual(jRandomHex().count, 32)
        XCTAssertEqual(jHex(255, 4), "00ff")
        XCTAssertEqual(jHex(-1), "ffffffff")
        XCTAssertEqual(jPad(7, 3), "007")
        XCTAssertEqual(jHash(1, 2, 3), 30817)
        XCTAssertEqual(jHashCode(1.5), 1073217536)
        let bits = JBitSet()
        bits.set(3)
        bits.set(70)
        XCTAssertEqual(bits.nextSetBit(4), 70)
        XCTAssertEqual(bits.cardinality(), 2)
        XCTAssertEqual(bits.nextClearBit(3), 4)
        let queue = JPriorityQueue<Int> { x, y in jCompare(x, y) }
        for v in [5, 1, 4, 1, 3] {
            queue.add(v)
        }
        var taken: [Int] = []
        while let v = queue.poll() {
            taken.append(v)
        }
        XCTAssertEqual(taken, [1, 1, 3, 4, 5])
    }

    func testAStoppedSearchEndsAtTheClock() throws {
        var ended = false
        var thread: Py.Stoppable? = nil
        let started = NSCondition()
        var running = false
        thread = Py.Stoppable({
            started.lock()
            running = true
            started.broadcast()
            started.unlock()
            do {
                while true {
                    _ = try Py.perfCounter()
                }
            } catch is Py.Stopped {
                ended = true
            } catch {
            }
        }, "search")
        thread!.start()
        started.lock()
        while !running {
            started.wait()
        }
        started.unlock()
        thread!.stopWork()
        thread!.join()
        XCTAssertTrue(ended)
        XCTAssertGreaterThan(try Py.perfCounter(), 0)
    }
}
