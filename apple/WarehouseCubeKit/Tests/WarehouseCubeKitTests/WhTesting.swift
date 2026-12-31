import Foundation
import XCTest
@testable import WarehouseCubeKit

/** JUnit's assertions as the tests of the pallet sections use them: plain functions, so that one `try` before the call covers its values. */
enum WhT {

    static func text(_ expected: String?, _ actual: String?, _ message: String = "", file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(expected, actual, message, file: file, line: line)
    }

    static func texts(_ expected: [String], _ actual: JList<String>, _ message: String = "", file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(expected, actual.a, message, file: file, line: line)
    }

    static func tone(_ expected: Tone?, _ actual: Tone?, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(expected, actual, file: file, line: line)
    }

    static func number(_ expected: Double, _ actual: Double?, _ tolerance: Double = 0, file: StaticString = #filePath, line: UInt = #line) {
        guard let n = actual else {
            XCTFail("expected " + jStr(expected) + " but was null", file: file, line: line)
            return
        }
        XCTAssertTrue(n == expected || abs(n - expected) <= tolerance, "expected " + jStr(expected) + " but was " + jStr(n), file: file, line: line)
    }

    static func whole(_ expected: Int, _ actual: Int?, _ message: String = "", file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(expected, actual, message, file: file, line: line)
    }

    static func yes(_ value: Bool, _ message: String = "", file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(value, message, file: file, line: line)
    }

    static func no(_ value: Bool, _ message: String = "", file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertFalse(value, message, file: file, line: line)
    }

    static func null(_ value: Any?, _ message: String = "", file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(jValue(value) == nil, message, file: file, line: line)
    }

    static func same(_ expected: PyDict?, _ actual: PyDict?, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(expected === actual, "not the same document", file: file, line: line)
    }

    /** Two records with the same values. */
    static func record<R: Equatable>(_ expected: R, _ actual: R, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(expected == actual, "not the same: " + String(describing: Mirror(reflecting: actual).children.map { $0.value }), file: file, line: line)
    }

    /** One document of a list. */
    static func at(_ list: PyList, _ i: Int) throws -> PyDict {
        return try Py.map(list.getChecked(i))
    }

    /** The texts under a key, one of each document. */
    static func each(_ list: PyList, _ key: String) throws -> JList<String> {
        let out = JList<String>()
        for d in try Py.maps(list) {
            out.add(try Docs.str(d, key, "null"))
        }
        return out
    }
}
