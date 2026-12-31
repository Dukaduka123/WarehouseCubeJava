import Foundation
import XCTest
@testable import WarehouseCubeKit

// PORT: a plain object stands in for JavaFX's `Region`.
final class SectionsTest: UiTestCase {
    private final class Region {
    }

    func testNothingIsMadeForAPlaceWithoutAScreen() throws {
        assertFalse(Sections.isRegistered("test.nothing"))
        assertNull(Sections.create("test.nothing", nil))
        assertNull(Sections.createDialog("test.nothing", nil))
    }

    func testAScreenIsMadeAnewEachTime() throws {
        Sections.register("test.screen") { _ in Region() }
        assertTrue(Sections.isRegistered("test.screen"))
        let first: Any? = Sections.create("test.screen", nil)
        let second: Any? = Sections.create("test.screen", nil)
        assertNotNull(first)
        assertNotSame(first, second)
        Sections.unregister("test.screen")
        assertFalse(Sections.isRegistered("test.screen"))
    }

    func testAScreenCanBeMadeFromTheStore() throws {
        let loop = TestLoop()
        let store = Store(FakeBackend(), loop, FakeHost(loop))
        var given: Store? = nil
        Sections.register("test.store") { s in
            given = s
            return Region()
        }
        _ = Sections.create("test.store", store)
        assertSame(store, given)
        Sections.unregister("test.store")
    }

    func testTheLaterRegistrationCounts() throws {
        let a = Region()
        let b = Region()
        Sections.register("test.twice") { _ in a }
        Sections.register("test.twice") { _ in b }
        assertSame(b, Sections.create("test.twice", nil))
        Sections.unregister("test.twice")
    }
}
