import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * Answers consolidation requests with the clock taken out: the clock the consolidation reads stands
 * at zero, so the search for whole pallets to empty never meets its 20 second deadline, and every
 * arrangement search gets a thousand times its time. On loads where that deadline is met (80 pallets
 * and more) the result otherwise depends on the speed of the computer and cannot be held against
 * another program's. `parity/compare_unhurried.py` writes the requests and compares the answers.
 *
 *     WAREHOUSECUBE_UNHURRIED=requests.json WAREHOUSECUBE_UNHURRIED_ANSWERS=answers.json swift test --filter ConsolidationUnhurried
 */
// PORT: in Java this is a program with `main(requests.json, answers.json)`, not a test. Here it is a
// test that is skipped unless the environment variable WAREHOUSECUBE_UNHURRIED names the file of the
// requests; the answers go to the file named by WAREHOUSECUBE_UNHURRIED_ANSWERS (or, without it, to
// the requests' path with ".answers.json" after it).
final class ConsolidationUnhurried: XCTestCase {

    func testMain() throws {
        let env: [String: String] = ProcessInfo.processInfo.environment
        guard let requestsPath = env["WAREHOUSECUBE_UNHURRIED"], !requestsPath.isEmpty else {
            throw XCTSkip("a slow manual check: set WAREHOUSECUBE_UNHURRIED to the file of the requests")
        }
        let answersPath: String = env["WAREHOUSECUBE_UNHURRIED_ANSWERS"] ?? (requestsPath + ".answers.json")
        // PORT: `Jobs` (the Java package `app`) is not ported yet, and a name that is not there does not
        // compile; the body is kept behind this condition until `App/Jobs.swift` exists. Then take the
        // condition away and check the two calls of `Jobs` against its real signatures.
        #if WAREHOUSECUBE_JOBS_PORTED
        let text = String(decoding: try jReadBytes(requestsPath), as: UTF8.self)
        let requests: PyList = try Py.list(Json.loads(text))
        // PORT: the Java ends the program afterwards (`System.exit(0)`); a test puts back what it replaced.
        let perfBefore = Palletize.perf
        let builderBefore = Palletize.builder
        defer {
            Palletize.perf = perfBefore
            Palletize.builder = builderBefore
        }
        Palletize.perf = { () throws -> Double in
            return 0.0
        }
        Palletize.builder = { (p: Pallets.Packaging, items: JList<ItemType>, mixed: Bool, options: PackOptions,
                               timeLimit: Double) throws -> Pallets.Build in
            return try Pallets.build(p, items, mixed, options, timeLimit * 1000.0)
        }
        let answers = PyList()
        for request in requests {
            let answer = PyDict()
            do {
                let job: PyDict = try Jobs.prepare(Py.map(Py.deepCopy(request)))
                // PORT: the shape of `Jobs.Emit` is a guess until `Jobs` is ported
                let result: PyDict = try Jobs.run(job, { (kind: String, payload: PyDict) throws -> Void in
                })
                answer.put("result", result)
            } catch let e as JException {
                answer.put("refused", e.getMessage())
                answer.put("type", String(describing: type(of: e)))
            }
            answers.add(answer)
            let strategy: String = jStr(try Py.map(Py.map(request).get("request")).get("strategy"))
            var said: Any? = answer.get("refused")
            if answer.get("result") != nil {
                said = try Py.map(answer.get("result")).get("message")
            }
            print(strategy + " " + jStr(said))
        }
        try jWriteBytes(answersPath, jUtf8(try Json.dumps(answers)))
        #else
        throw XCTSkip("Jobs (the package app) is not ported to Swift yet; the answers would have gone to " + answersPath)
        #endif
    }
}
