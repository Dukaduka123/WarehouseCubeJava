import Foundation
import XCTest
@testable import WarehouseCubeKit

/** What the reference tests of the importer share: input files and the shape of recorded results. */
enum ImporterCases {

    static let BASE: String = "io/importer/"

    static func file(_ name: String) throws -> [UInt8] {
        let data: Data = try Data(contentsOf: Golden.url(BASE + "files/" + name))
        return [UInt8](data)
    }

    /** The bytes of a case: a stored file, or data that is made here because it is too large to store. */
    static func data(_ c: PyDict) throws -> [UInt8] {
        if c.get("file") != nil {
            return try file(Py.s(c.get("file")))
        }
        let g: PyDict = try Py.map(c.get("generate"))
        if g.containsKey("zeros") {
            return [UInt8](repeating: 0, count: try Py.i(g.get("zeros")))
        }
        let r: PyList = try Py.list(g.get("repeat"))
        var out: [UInt8] = jUtf8(try Py.s(r.getChecked(0)))
        let line: [UInt8] = jUtf8(try Py.s(r.getChecked(1)))
        let n: Int = try Py.i(r.getChecked(2))
        for _ in 0..<n {
            out.append(contentsOf: line)
        }
        return out
    }

    static func tables(_ sheets: JMap<ExactText, Importer.Table>) -> PyDict {
        let out = PyDict()
        for e in sheets.entrySet() {
            let t: Importer.Table = e.value
            if let why = t.failure {
                out.put(e.key.text, Py.dict("failure", why.getMessage()))
            } else {
                out.put(e.key.text, Py.dict("columns", t.columns, "rows", t.rows, "numbers", t.numbers))
            }
        }
        return out
    }

    /** Line identities are random: they are replaced by their position, also where pallets refer to them. */
    @discardableResult
    static func tidy(_ lines: JList<PyDict>, _ pallets: JList<PyDict>, _ result: PyDict) throws -> PyDict {
        let ids = JMap<String, String>()
        for i in 0..<lines.size() {
            let id: String = try Py.s(lines.get(i).get("id"))
            if !id.jMatches("f-[0-9a-f]{10}") {
                throw AssertionError("line id " + id)
            }
            ids.put(id, "L" + String(i))
        }
        if ids.size() != lines.size() {
            throw AssertionError("line ids are not unique")
        }
        for line in lines {
            line.put("id", ids.get(try Py.s(line.get("id"))))
        }
        for pallet in pallets {
            for c in try Py.maps(pallet.get("contents")) {
                let id: String = try Py.s(c.get("line_id"))
                guard let to = ids.get(id) else {
                    throw AssertionError("pallet refers to an unknown line " + id)
                }
                c.put("line_id", to)
            }
        }
        return result
    }

    static func copyRows(_ rows: Any?) throws -> PyList {
        let out = PyList()
        for r in try Py.list(Py.deepCopy(rows)) {
            out.add(try Py.map(r))
        }
        return out
    }
}
