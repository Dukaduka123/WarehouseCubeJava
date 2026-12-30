import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Reference results and the comparison used by the reference tests: deep, order-sensitive for
 * lists, sensitive to whole number versus float, with floats equal to a relative 1e-9.
 * The reference files are those of the Java program, read where they lie (src/test/resources/golden).
 */
enum Golden {
    /** The folder of the repository, found from the place of this file. */
    static let repository: URL = {
        var url = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 {
            url.deleteLastPathComponent()
        }
        return url
    }()

    static func url(_ path: String) -> URL {
        return repository.appendingPathComponent("src/test/resources/golden/" + path)
    }

    static func text(_ path: String) throws -> String {
        let data = try Data(contentsOf: url(path))
        return String(decoding: data, as: UTF8.self)
    }

    /** Reads `src/test/resources/golden/<path>` as a document. */
    static func load(_ path: String) throws -> Any? {
        return try Json.loads(try text(path))
    }

    static func loadMap(_ path: String) throws -> PyDict {
        return try Py.map(try load(path))
    }

    /** Fails with every difference found (up to 40), each with its path in the document. */
    static func assertSame(_ expected: Any?, _ actual: Any?, _ relTol: Double = 1e-9, ignoring ignoredKeys: [String] = [],
                           file: StaticString = #filePath, line: UInt = #line) {
        let diffs = differences(expected, actual, relTol, ignoring: ignoredKeys)
        if !diffs.isEmpty {
            XCTFail(String(diffs.count) + (diffs.count >= 40 ? "+" : "") + " difference(s) from the reference:\n  "
                    + diffs.joined(separator: "\n  "), file: file, line: line)
        }
    }

    /** Every difference found (up to 40), each with its path in the document; empty when they are the same. */
    static func differences(_ expected: Any?, _ actual: Any?, _ relTol: Double = 1e-9, ignoring ignoredKeys: [String] = []) -> [String] {
        var diffs: [String] = []
        compare("$", expected, actual, relTol, Set(ignoredKeys), &diffs)
        return diffs
    }

    private static func show(_ value: Any?) -> String {
        guard let v = jValue(value) else {
            return "null"
        }
        var s = v is String ? "\"" + Py.str(v) + "\"" : Py.str(v)
        s += Py.isInt(v) ? " (int)" : Py.isFloat(v) ? " (float)" : ""
        return s.count > 160 ? String(s.prefix(160)) + "..." : s
    }

    private static func compare(_ path: String, _ expected: Any?, _ actual: Any?, _ tol: Double, _ ignore: Set<String>, _ out: inout [String]) {
        if out.count >= 40 {
            return
        }
        let e0 = jValue(expected)
        let a0 = jValue(actual)
        guard let e = e0, let a = a0 else {
            if e0 != nil || a0 != nil {
                out.append(path + ": expected " + show(e0) + " but was " + show(a0))
            }
            return
        }
        if let em = e as? AnyJMap {
            guard let am = a as? AnyJMap else {
                out.append(path + ": expected an object but was " + show(a))
                return
            }
            for key in em.anyKeys() {
                let k = jStr(key.base)
                if ignore.contains(k) {
                    continue
                }
                if !am.anyHas(key) {
                    out.append(path + "." + k + ": missing (expected " + show(em.anyGet(key)) + ")")
                } else {
                    compare(path + "." + k, em.anyGet(key), am.anyGet(key), tol, ignore, &out)
                }
            }
            for key in am.anyKeys() where !em.anyHas(key) && !ignore.contains(jStr(key.base)) {
                out.append(path + "." + jStr(key.base) + ": not in the reference (was " + show(am.anyGet(key)) + ")")
            }
            let ek = em.anyKeys().filter { am.anyHas($0) }.map { jStr($0.base) }
            let ak = am.anyKeys().filter { em.anyHas($0) }.map { jStr($0.base) }
            if ek != ak {
                out.append(path + ": keys in another order: expected " + ek.description + " but was " + ak.description)
            }
            return
        }
        if let el = e as? AnyJList {
            guard let al = a as? AnyJList else {
                out.append(path + ": expected a list but was " + show(a))
                return
            }
            if el.anyCount != al.anyCount {
                out.append(path + ": expected " + String(el.anyCount) + " items but was " + String(al.anyCount))
            }
            for i in 0..<Swift.min(el.anyCount, al.anyCount) {
                compare(path + "[" + String(i) + "]", el.anyGet(i), al.anyGet(i), tol, ignore, &out)
            }
            return
        }
        if Py.isNumber(e) {
            if !Py.isNumber(a) || Py.isInt(e) != Py.isInt(a) {
                out.append(path + ": expected " + show(e) + " but was " + show(a))
                return
            }
            let x = Py.number(e)
            let y = Py.number(a)
            if Py.isInt(e) ? jEquals(e, a) : (x == y || (x.isNaN && y.isNaN)) {
                return
            }
            if Py.isInt(e) || !(abs(x - y) <= tol * Swift.max(1.0, Swift.max(abs(x), abs(y)))) {
                out.append(path + ": expected " + show(e) + " but was " + show(a))
            }
            return
        }
        if !jEquals(e, a) {
            out.append(path + ": expected " + show(e) + " but was " + show(a))
        }
    }
}

/** Java's `assertEquals` for values of any kind: the same kind and the same content. */
func assertEquals(_ expected: Any?, _ actual: Any?, _ message: @autoclosure () -> String = "",
                  file: StaticString = #filePath, line: UInt = #line) {
    if !jEquals(expected, actual) {
        XCTFail(message() + ": expected <" + Py.str(expected) + "> but was <" + Py.str(actual) + ">", file: file, line: line)
    }
}
