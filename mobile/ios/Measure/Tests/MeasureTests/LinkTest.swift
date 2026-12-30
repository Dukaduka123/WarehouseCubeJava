import Foundation
import XCTest
@testable import Measure

/**
 * The address of the desktop and the JSON that goes to and fro. The Java test of the requests
 * themselves (whatIsSentAndWhatComesBack) needs a small HTTP server and is not here.
 */
final class LinkTest: XCTestCase {
    static let TOKEN: String = "AbCdEfGhIjKlMnOpQrSt_-"

    func testOnlyTheAddressTheDesktopShows() throws {
        let token: String = LinkTest.TOKEN
        let parsed: DeskAddress? = DeskAddress.parse("http://192.168.1.20:53124/l/" + token + "/")
        let a: DeskAddress = try XCTUnwrap(parsed)
        XCTAssertEqual("192.168.1.20", a.host)
        XCTAssertEqual(53124, a.port)
        XCTAssertEqual("http://192.168.1.20:53124/l/" + token + "/", a.base())
        XCTAssertEqual("192.168.1.20:53124", a.shown())
        XCTAssertNotNil(DeskAddress.parse(" http://10.0.0.7:8080/l/" + token + " "))
        XCTAssertNotNil(DeskAddress.parse("http://172.20.1.1:8080/l/" + token + "/#no-scan-app"))
        var refused: [String?] = []
        refused.append(nil)
        refused.append("")
        refused.append("https://192.168.1.20:53124/l/" + token + "/")
        refused.append("http://example.com:80/l/" + token + "/")
        refused.append("http://8.8.8.8:80/l/" + token + "/")
        refused.append("http://172.32.0.1:80/l/" + token + "/")
        refused.append("http://192.168.1.20:53124/x/" + token + "/")
        refused.append("http://192.168.1.20:53124/l/short/")
        refused.append("http://192.168.1.20:99999/l/" + token + "/")
        refused.append("http://192.168.1.999:80/l/" + token + "/")
        refused.append("http://192.168.1.20:53124/l/" + token + "/state")
        refused.append("http://192.168.1.20@evil.example:80/l/" + token + "/")
        for no in refused {
            let words: String = no ?? "null"
            XCTAssertNil(DeskAddress.parse(no), words)
        }
    }

    func testJson() throws {
        let doc: Json.Map = try Json.object("{\"ok\": true, \"n\": -1.5e2, \"s\": \"a\\\"b\\u00e9\\n\", \"list\": [1, null, {\"x\": false}], \"o\": {}}")
        let ok: Bool? = doc.get("ok") as? Bool
        XCTAssertEqual(true, ok)
        let n: Double? = doc.get("n") as? Double
        XCTAssertEqual(-150.0, n)
        let s: String? = doc.get("s") as? String
        XCTAssertEqual("a\"b\u{00e9}\n", s)
        let list: [Any?]? = doc.get("list") as? [Any?]
        XCTAssertNotNil(list)
        if let members = list {
            XCTAssertEqual(3, members.count)
        }
        let again: Json.Map = try Json.object(Json.write(doc))
        XCTAssertTrue(doc.equals(again), "the document written and read again is the same")
        var ordered = Json.Map()
        ordered.put("a", 1)
        ordered.put("b", 2.5)
        ordered.put("c", "x\\y")
        XCTAssertEqual("{\"a\":1,\"b\":2.5,\"c\":\"x\\\\y\"}", Json.write(ordered))
        let badTexts: [String] = ["", "{", "[1,]", "{\"a\" 1}", "\"open", "{} x", "nul", "[1 2]"]
        for bad in badTexts {
            XCTAssertThrowsError(try Json.read(bad), bad) { error in
                XCTAssertTrue(error is Json.Malformed, bad)
            }
        }
        XCTAssertThrowsError(try Json.object("[1]")) { error in
            XCTAssertTrue(error is Json.Malformed)
        }
    }

    func testTheStateOfTheDesktop() throws {
        let waiting: Json.Map = try Json.object("{\"ok\":true,\"project\":\"Dock 4\",\"units\":{\"length\":\"in\",\"weight\":\"lb\"},\"plan\":null,"
            + "\"scan\":{\"id\":\"r7\",\"kind\":\"line\",\"title\":\"SKU-1 Widget\",\"text\":\"The computer is waiting for the size of SKU-1.\"}}")
        let s: DeskClient.State = DeskClient.stateOf(waiting)
        XCTAssertTrue(s.ok)
        XCTAssertEqual("Dock 4", s.project)
        XCTAssertEqual("in", s.lengthUnit)
        let scan: DeskClient.Request = try XCTUnwrap(s.scan)
        XCTAssertEqual("r7", scan.id)
        XCTAssertEqual("line", scan.kind)
        let idle: Json.Map = try Json.object("{\"ok\":true,\"scan\":null}")
        XCTAssertNil(DeskClient.stateOf(idle).scan)
        let notReady: Json.Map = try Json.object("{\"ok\":false,\"error\":\"The desktop program is not ready.\"}")
        let no: DeskClient.State = DeskClient.stateOf(notReady)
        XCTAssertFalse(no.ok)
        XCTAssertEqual("The desktop program is not ready.", no.error)
    }
}
