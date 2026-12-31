import Foundation
import XCTest
@testable import WarehouseCubeKit

/** JUnit's assertions by their names, for the tests of the package `ui`. (`assertEquals` stands in Golden.swift.) */
class UiTestCase: XCTestCase {

    func assertTrue(_ v: Bool?, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(true, v, file: file, line: line)
    }

    func assertFalse(_ v: Bool?, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(false, v, file: file, line: line)
    }

    func assertNull(_ v: Any?, file: StaticString = #filePath, line: UInt = #line) {
        if let x = jValue(v) {
            XCTFail("expected null but was <" + jStr(x as Any?) + ">", file: file, line: line)
        }
    }

    func assertNotNull(_ v: Any?, file: StaticString = #filePath, line: UInt = #line) {
        if jValue(v) == nil {
            XCTFail("expected a value but was null", file: file, line: line)
        }
    }

    private static func one(_ a: Any?, _ b: Any?) -> Bool {
        guard let x = jValue(a), let y = jValue(b) else {
            return jValue(a) == nil && jValue(b) == nil
        }
        return (x as AnyObject) === (y as AnyObject)
    }

    /** The very same object. */
    func assertSame(_ a: Any?, _ b: Any?, file: StaticString = #filePath, line: UInt = #line) {
        if !UiTestCase.one(a, b) {
            XCTFail("expected the same object", file: file, line: line)
        }
    }

    func assertNotSame(_ a: Any?, _ b: Any?, file: StaticString = #filePath, line: UInt = #line) {
        if UiTestCase.one(a, b) {
            XCTFail("expected another object", file: file, line: line)
        }
    }

    /** Numbers that differ by no more than `delta`. */
    func assertNear(_ a: Double, _ b: Double, _ delta: Double, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(a, b, accuracy: delta, file: file, line: line)
    }

    func assertNear(_ a: JList<Double>, _ b: JList<Double>, _ delta: Double, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(a.size(), b.size(), file: file, line: line)
        for i in 0..<Swift.min(a.size(), b.size()) {
            XCTAssertEqual(a.get(i), b.get(i), accuracy: delta, file: file, line: line)
        }
    }

    func names(_ items: String...) -> JList<String> {
        return JList<String>(items)
    }

    func docs(_ items: PyDict...) -> JList<PyDict> {
        return JList<PyDict>(items)
    }
}
