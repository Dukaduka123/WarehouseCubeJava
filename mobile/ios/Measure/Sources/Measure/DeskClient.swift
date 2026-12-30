import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/** Java's IOException: the desktop was not reached, or gave no answer that can be used. */
private struct DeskFailure: Error {
    let message: String

    init(_ message: String) {
        self.message = message
    }
}

/** Gathers the answer to one request and says when it is complete. */
private final class DeskCollector: NSObject, URLSessionDataDelegate {
    private let lock: NSLock = NSLock()
    private var begun: Bool = false
    private var body: Data = Data()
    private var code: Int = 0
    private var failure: String? = nil
    let done: DispatchSemaphore = DispatchSemaphore(value: 0)

    /** True once the request's body has gone out or something of the answer has come in: the computer was reached. */
    func hasBegun() -> Bool {
        lock.lock()
        let b: Bool = begun
        lock.unlock()
        return b
    }

    func failureText() -> String? {
        lock.lock()
        let f: String? = failure
        lock.unlock()
        return f
    }

    func statusCode() -> Int {
        lock.lock()
        let c: Int = code
        lock.unlock()
        return c
    }

    func received() -> Data {
        lock.lock()
        let d: Data = body
        lock.unlock()
        return d
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didSendBodyData bytesSent: Int64, totalBytesSent: Int64, totalBytesExpectedToSend: Int64) {
        lock.lock()
        begun = true
        lock.unlock()
    }

    /** No redirection is followed: the answer that asks for one is the answer. */
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse, completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        lock.lock()
        begun = true
        if let http = response as? HTTPURLResponse {
            code = http.statusCode
        }
        lock.unlock()
        completionHandler(URLSession.ResponseDisposition.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        var tooLarge = false
        lock.lock()
        begun = true
        body.append(data)
        if body.count > 8 * 1024 * 1024 {
            if failure == nil {
                failure = "the answer is too large"
            }
            tooLarge = true
        }
        lock.unlock()
        if tooLarge {
            dataTask.cancel()
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        lock.lock()
        if error != nil && failure == nil {
            failure = "no answer"
        }
        lock.unlock()
        done.signal()
    }
}

/**
 * The talk with the desktop program over the address of its page for phones. Three things are
 * sent, each a measured size in centimetres: the answer to a scan the desktop asked for, a box
 * for the freight list, the measured size of a pallet of the plan. Calls wait for the answer:
 * not for the interface thread.
 */
public final class DeskClient {
    /** What the desktop said to a request. */
    public final class Answer {
        public let ok: Bool
        /** The sentence of the desktop, or why it could not be reached. */
        public let message: String
        /** True when the desktop was not reached at all: nothing was recorded. */
        public let unreachable: Bool
        /** For a pallet: whether the plan needs review because of the size. */
        public let review: Bool
        public let state: Json.Map?

        public init(_ ok: Bool, _ message: String, _ unreachable: Bool, _ review: Bool, _ state: Json.Map?) {
            self.ok = ok
            self.message = message
            self.unreachable = unreachable
            self.review = review
            self.state = state
        }
    }

    /** What the desktop waits for: the member `scan` of its state. */
    public final class Request {
        public let id: String
        public let kind: String?
        public let title: String?
        public let text: String?

        public init(_ id: String, _ kind: String?, _ title: String?, _ text: String?) {
            self.id = id
            self.kind = kind
            self.title = title
            self.text = text
        }
    }

    /** What the desktop shows the phone. */
    public final class State {
        public let ok: Bool
        public let error: String?
        public let project: String?
        /** The length unit of the project: "in" or "cm". */
        public let lengthUnit: String?
        public let scan: Request?

        public init(_ ok: Bool, _ error: String?, _ project: String?, _ lengthUnit: String?, _ scan: Request?) {
            self.ok = ok
            self.error = error
            self.project = project
            self.lengthUnit = lengthUnit
            self.scan = scan
        }
    }

    public static let UNREACHABLE: String = "The computer was not reached. The phone must be on the same network (the same Wi-Fi), "
        + "and the page for phones must be switched on in WarehouseCube. Nothing was recorded."

    // the Java field address: named otherwise here, as a method has that name
    private let deskAddress: DeskAddress
    public var connectMillis: Int = 4000
    /** The desktop may take up to a minute to carry an action out. */
    public var readMillis: Int = 70000

    public init(_ address: DeskAddress) {
        self.deskAddress = address
    }

    public func address() -> DeskAddress {
        return deskAddress
    }

    public func state() -> State {
        do {
            let text: String = try request("GET", "state", nil)
            let doc: Json.Map = try Json.object(text)
            return DeskClient.stateOf(doc)
        } catch {
            return State(false, DeskClient.UNREACHABLE, nil, nil, nil)
        }
    }

    public static func stateOf(_ doc: Json.Map) -> State {
        if !isTrue(doc.get("ok")) {
            var why: String = "The desktop program is not ready."
            if let given = Json.str(doc, "error") {
                why = given
            }
            return State(false, why, nil, nil, nil)
        }
        let scan: Json.Map? = Json.map(doc.get("scan"))
        var request: Request? = nil
        if let id = Json.str(scan, "id") {
            request = Request(id, Json.str(scan, "kind"), Json.str(scan, "title"), Json.str(scan, "text"))
        }
        let unit: String? = Json.str(Json.map(doc.get("units")), "length")
        return State(true, nil, Json.str(doc, "project"), unit, request)
    }

    /** Java's `Boolean.TRUE.equals(v)`. */
    private static func isTrue(_ v: Any?) -> Bool {
        guard let given = v else {
            return false
        }
        if type(of: given) != Bool.self {
            return false
        }
        if let b = given as? Bool {
            return b
        }
        return false
    }

    /** Answer a scan the desktop asked for. */
    public func answerScan(_ requestId: String, _ m: Measurement) -> Answer {
        var body: Json.Map = DeskClient.size(m)
        body.put("request", requestId)
        body.put("quality", m.quality.key)
        if m.spread != nil {
            let tenths: Double = (m.worstSpread() * 10000).rounded(.toNearestOrEven) / 10
            body.put("spread_mm", tenths)
        }
        return post("scan", body)
    }

    /** A box for the freight list. `weightKg` nil: not known. */
    public func addBox(_ name: String, _ code: String?, _ quantity: Int, _ weightKg: Double?, _ m: Measurement) -> Answer {
        var body: Json.Map = DeskClient.size(m)
        body.put("name", name)
        if let given = code {
            body.put("code", given)
        } else {
            body.put("code", "")
        }
        body.put("quantity", quantity)
        if let weight = weightKg {
            body.put("weight_kg", weight)
        }
        body.put("source", "scan")
        return post("add_box", body)
    }

    /** The measured size of a pallet of the plan. `check`: only ask what the plan would say to it. */
    public func measurePallet(_ label: String, _ m: Measurement, _ check: Bool) -> Answer {
        var body: Json.Map = DeskClient.size(m)
        body.put("label", label)
        body.put("check", check)
        return post("measure", body)
    }

    /** Length, width and height in centimetres, to a tenth of a millimetre. */
    public static func size(_ m: Measurement) -> Json.Map {
        var body = Json.Map()
        let lengthCm: Double = (m.length * 10000).rounded(.toNearestOrEven) / 100
        let widthCm: Double = (m.width * 10000).rounded(.toNearestOrEven) / 100
        let heightCm: Double = (m.height * 10000).rounded(.toNearestOrEven) / 100
        body.put("length_cm", lengthCm)
        body.put("width_cm", widthCm)
        body.put("height_cm", heightCm)
        return body
    }

    private func post(_ what: String, _ body: Json.Map) -> Answer {
        let text: String
        do {
            text = try request("POST", what, Json.write(body))
        } catch {
            return Answer(false, DeskClient.UNREACHABLE, true, false, nil)
        }
        do {
            let doc: Json.Map = try Json.object(text)
            let ok: Bool = DeskClient.isTrue(doc.get("ok"))
            let words: String? = Json.str(doc, ok ? "message" : "error")
            var said: String = ok ? "Recorded." : "The desktop program did not record it."
            if let given = words {
                said = given
            }
            let review: Bool = DeskClient.isTrue(doc.get("review"))
            return Answer(ok, said, false, review, Json.map(doc.get("state")))
        } catch {
            return Answer(false, "The answer of the desktop program could not be read. Look at its screen: it shows what is recorded.", false, false, nil)
        }
    }

    /**
     * One request, waited for. Java gives the connection `connectMillis` to come about and then
     * every read `readMillis`. Here the request is given up when, after `connectMillis`, neither
     * its body has gone out nor anything of the answer has come in; after that the answer may
     * pause for up to `readMillis`.
     */
    private func request(_ method: String, _ what: String, _ body: String?) throws -> String {
        guard let url = URL(string: deskAddress.base() + what) else {
            throw DeskFailure("no address")
        }
        let readSeconds: Double = Double(readMillis) / 1000.0
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.cachePolicy = URLRequest.CachePolicy.reloadIgnoringLocalCacheData
        req.timeoutInterval = readSeconds
        if let sent = body {
            req.httpBody = Data(sent.utf8)
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }
        let config = URLSessionConfiguration.ephemeral
        config.requestCachePolicy = URLRequest.CachePolicy.reloadIgnoringLocalCacheData
        config.urlCache = nil
        config.timeoutIntervalForRequest = readSeconds
        let collector = DeskCollector()
        let session = URLSession(configuration: config, delegate: collector, delegateQueue: nil)
        let task = session.dataTask(with: req)
        task.resume()
        let connectBy: DispatchTime = DispatchTime.now() + DispatchTimeInterval.milliseconds(connectMillis)
        if collector.done.wait(timeout: connectBy) == DispatchTimeoutResult.timedOut {
            if !collector.hasBegun() {
                task.cancel()
                session.invalidateAndCancel()
                throw DeskFailure("the connection timed out")
            }
            collector.done.wait()
        }
        session.finishTasksAndInvalidate()
        if let failure = collector.failureText() {
            throw DeskFailure(failure)
        }
        let code: Int = collector.statusCode()
        let all: Data = collector.received()
        if all.count == 0 {
            throw DeskFailure("empty answer (\(code))")
        }
        return String(decoding: all, as: UTF8.self)
    }
}
