import Foundation
import XCTest
@testable import WarehouseCubeKit

final class TracksTest: XCTestCase {
    // The Java test of `TrackSet` (it remembers columns for the drawn table) has no counterpart here.

    func testFixedColumnsKeepTheirWidthAndTheOthersShareTheRest() {
        let tracks = JList<Tracks.Track>.of(Tracks.px(40), Tracks.flex(50, 1), Tracks.flex(50, 3))
        XCTAssertEqual([40, 100, 300], Tracks.resolve(tracks, 440))
        XCTAssertEqual(140, Tracks.minWidth(tracks))
    }

    func testAColumnNeverGetsNarrowerThanItsMinimum() {
        let tracks = JList<Tracks.Track>.of(Tracks.flex(100, 1), Tracks.flex(20, 3))
        XCTAssertEqual([100, 100], Tracks.resolve(tracks, 200))
        XCTAssertEqual([100, 300], Tracks.resolve(tracks, 400))
    }

    func testARowThatIsTooNarrowGivesEveryColumnItsMinimum() {
        let tracks = JList<Tracks.Track>.of(Tracks.px(40), Tracks.flex(100, 1), Tracks.flex(60, 2))
        XCTAssertEqual([40, 100, 60], Tracks.resolve(tracks, 120))
    }

    func testOnlyFixedColumns() {
        XCTAssertEqual([30, 50], Tracks.resolve(JList<Tracks.Track>.of(Tracks.px(30), Tracks.px(50)), 500))
        XCTAssertEqual([], Tracks.resolve(JList<Tracks.Track>(), 500))
    }
}
