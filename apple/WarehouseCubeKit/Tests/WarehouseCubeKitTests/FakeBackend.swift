import Foundation
import XCTest
@testable import WarehouseCubeKit

/**
 * A backend that answers from a script and writes down every call: the method, the
 * parameters as sent, in the order they arrived.
 */
// PORT: `call` cannot throw in Swift. What a handler throws is given back as raw text, which is no JSON.
final class FakeBackend: Backend {
    final class Call {
        let method: String
        let json: String
        let params: PyDict

        init(_ method: String, _ json: String, _ params: PyDict) {
            self.method = method
            self.json = json
            self.params = params
        }
    }

    let calls = JList<Call>()
    private let handlers = JMap<String, (PyDict) throws -> Any?>()
    private let queued = JMap<String, PyList>()

    init() {
    }

    /** Answer every call of a method with what the function gives (a document, or raw text). */
    @discardableResult
    func on(_ method: String, _ handler: @escaping (PyDict) throws -> Any?) -> FakeBackend {
        handlers.put(method, handler)
        return self
    }

    /** Answer the next call of a method with this, before the handler is asked. */
    @discardableResult
    func next(_ method: String, _ answer: Any?) -> FakeBackend {
        queued.computeIfAbsent(method) { _ in PyList() }.add(answer)
        return self
    }

    func call(_ method: String?, _ paramsJson: String?) -> String {
        do {
            let name: String = try jNeed(method)
            let json: String = try jNeed(paramsJson)
            let params: PyDict = try jNeed(Docs.map(Js.parse(json)))
            calls.add(Call(name, json, params))
            var answer: Any? = FakeBackend.ok()
            if let q = queued.get(name), !q.isEmpty() {
                answer = q.removeAt(0)
            } else if let handler = handlers.get(name) {
                answer = try handler(params)
            }
            if let text = jValue(answer) as? String {
                return text
            }
            return Js.stringify(answer)
        } catch {
            return UiApi.errorText(error)
        }
    }

    /** The methods called so far, in order. */
    func methods() -> JList<String> {
        let out = JList<String>()
        for c in calls {
            out.add(c.method)
        }
        return out
    }

    /** The calls of one method, in order. */
    func of(_ method: String) -> JList<Call> {
        let out = JList<Call>()
        for c in calls {
            if c.method == method {
                out.add(c)
            }
        }
        return out
    }

    func last(_ method: String) -> Call? {
        return of(method).a.last
    }

    func forget() {
        calls.clear()
    }

    /** A successful answer with these fields. */
    static func ok(_ kv: Any?...) -> PyDict {
        let m: PyDict = Docs.of("ok", true)
        m.putAll(Docs.dictOf(kv))
        return m
    }

    /** A refusal with a message for the user. */
    static func refuse(_ message: String) -> PyDict {
        return Docs.of("ok", false, "error", message)
    }
}
