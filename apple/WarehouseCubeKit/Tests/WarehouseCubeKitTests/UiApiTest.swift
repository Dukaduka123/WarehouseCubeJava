import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The door to the backend and the promises its answers arrive in. (Java: `ApiTest` of the package `ui.state`.) */
final class UiApiTest: UiTestCase {
    private let loop = TestLoop()
    private let backend = FakeBackend()
    private lazy var api = UiApi(backend, loop)

    private func words<T>(_ p: Promise<T>) -> String {
        guard let e = p.error() else {
            return "no error"
        }
        return UiApi.errorText(e)
    }

    func testSendsTheParametersAsWrittenAndGivesTheAnswer() throws {
        backend.on("check_truck") { _ in FakeBackend.ok("problems", Docs.listOf(), "usable_volume_m3", 12.0) }
        let truck: PyDict = Docs.of("id", "t1", "length_cm", 1600.0, "width_cm", 251.46, "note", "é \"x\"\n")
        let answer: Promise<PyDict> = api.checkTruck(truck)
        assertFalse(answer.isSettled())
        loop.run()
        let sent: String = "{\"truck\":{\"id\":\"t1\",\"length_cm\":1600,\"width_cm\":251.46,\"note\":\"é \\\"x\\\"\\n\"}}"
        assertEquals(sent, backend.calls.get(0).json)
        assertEquals(12, answer.value()?.get("usable_volume_m3"))
        assertEquals(true, answer.value()?.get("ok"))
    }

    func testMakesCallsInTheOrderAsked() throws {
        _ = api.setDirty(true)
        _ = api.jobStatus("j1")
        _ = api.call("custom", nil)
        _ = api.planOrientations(Docs.of("id", "p1"), 3)
        loop.run()
        assertEquals(names("set_dirty", "job_status", "custom", "plan_orientations"), backend.methods())
        assertEquals("{}", backend.calls.get(2).json)
        assertEquals("{\"plan\":{\"id\":\"p1\"},\"line\":3}", backend.calls.get(3).json)
    }

    // PORT: a backend cannot throw in Swift, so the case "crashed" is an answer that is no JSON.
    func testTurnsARefusalIntoAFailureWithTheBackendsWords() throws {
        backend.next("project_open", FakeBackend.refuse("The file is damaged."))
        backend.next("project_open", Docs.of("ok", false))
        backend.next("project_open", "[1,2]")
        backend.next("project_open", "<html>")
        backend.next("project_open", "crashed")
        let all = JList<Promise<PyDict>>()
        for _ in 0..<5 {
            all.add(api.projectOpen(nil))
        }
        loop.run()
        assertEquals("project_open", (all.get(0).error() as? ApiError)?.method())
        assertEquals("The file is damaged.", words(all.get(0)))
        assertEquals("Something went wrong.", words(all.get(1)))
        assertEquals("The backend gave no usable answer (project_open).", words(all.get(2)))
        assertTrue(words(all.get(3)).hasPrefix("The application did not answer (project_open): "))
        assertTrue(words(all.get(4)).hasPrefix("The application did not answer (project_open): "))
        assertNull(all.get(0).value())
    }

    func testLeavesOutThePlansForThePalletMethods() throws {
        let project: PyDict = Docs.of("name", "X", "plans", Docs.listOf(1), "remaining", Docs.listOf(), "pallets", Docs.listOf())
        assertEquals(names("name", "pallets"), JList<String>(UiApi.whProject(project).keySet()))
        assertEquals(4, project.size())
        assertEquals("AQID", UiApi.bytesToBase64([1, 2, 3]))
    }

    func testCallsListenersAfterTheRunningCodeAndInOrder() throws {
        let seen = JList<String>()
        let p = Promise<String>(loop)
        p.thenRun { v in seen.add("first " + v) }
        p.resolve("a")
        p.resolve("b")
        p.thenRun { v in seen.add("second " + v) }
        seen.add("still running")
        loop.run()
        assertEquals(names("still running", "first a", "second a"), seen)
    }

    func testPassesFailuresAlongUntilSomethingRescuesThem() throws {
        let seen = JList<String>()
        let loop: TestLoop = self.loop
        let failed: Promise<Int> = Promise<Int>.resolved(loop, 1).then { (v: Int) throws -> Int in
            if v == 1 {
                throw IllegalStateException("broke")
            }
            return v
        }
        let texts: Promise<String> = failed.then { (v: Int) throws -> String in "value " + String(v) }
        let out: Promise<String> = texts.finallyDo { seen.add("finally") }.rescue { e in "rescued " + UiApi.errorText(e) }
        let later: Promise<String> = Promise<Int>.resolved(loop, 2).thenAsync { (v: Int) throws -> Promise<String> in
            let inner = Promise<String>(loop)
            loop.later(50) { inner.resolve("later " + String(v)) }
            return inner
        }
        let refused: Promise<String> = Promise<String>.rejected(loop, ApiError("m", "no"))
        let viaAsync: Promise<String> = refused.rescueAsync { _ in Promise<String>.resolved(loop, "again") }
        loop.run()
        assertEquals("rescued broke", out.value())
        assertEquals(names("finally"), seen)
        assertFalse(later.isSettled())
        assertEquals("again", viaAsync.value())
        loop.advance(50)
        assertEquals("later 2", later.value())
        let bad: Promise<String> = Promise<String>.rejected(loop, ApiError("m", "bad"))
        let all: Promise<Void> = Promise<Void>.all(loop, JList<AnyPromise>([out, later]))
        let none: Promise<Void> = Promise<Void>.all(loop, JList<AnyPromise>())
        let broken: Promise<Void> = Promise<Void>.all(loop, JList<AnyPromise>([out, bad]))
        loop.run()
        assertTrue(all.isSettled())
        assertNull(all.error())
        assertTrue(none.isSettled())
        assertEquals("bad", words(broken))
    }
}
