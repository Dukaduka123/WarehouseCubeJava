import Foundation
import XCTest
@testable import WarehouseCubeKit

/** The camera of a picture of a truck, found from marked corners. */
final class TruckPhotoTest: XCTestCase {
    private let room = TruckPhoto.Room(1600.2, 251.46, 274.32, 248.92, 269.24)
    private let width: Double = 3024
    private let height: Double = 4032

    private func camera(_ from: [Double], _ at: [Double], _ film: Double) -> TruckPhoto.Camera {
        return TruckPhoto.Camera.looking(from, at, TruckPhoto.focalPixels(film, width, height), width, height)
    }

    private func marks(_ c: TruckPhoto.Camera, _ corners: [[Double]]) throws -> [TruckPhoto.Spot] {
        return try corners.map { try XCTUnwrap(c.project($0)) }
    }

    /** The largest miss in pixels over points all through the trailer. */
    private func miss(_ a: TruckPhoto.Camera, _ b: TruckPhoto.Camera) throws -> Double {
        var most: Double = 0
        for x in [0.0, 400, 900, 1500] {
            for y in [0.0, 120, 251] {
                for z in [0.0, 130, 270] {
                    let p = try XCTUnwrap(a.project([x, y, z]))
                    let q = try XCTUnwrap(b.project([x, y, z]))
                    most = Swift.max(most, ((p.x - q.x) * (p.x - q.x) + (p.y - q.y) * (p.y - q.y)).squareRoot())
                }
            }
        }
        return most
    }

    private var views: [([Double], [Double])] {
        return [
            ([2000, 125.73, 160], [0, 125.73, 130]),          // straight in
            ([1980, 60, 165], [300, 150, 100]),               // from the left
            ([2100, 330, 150], [700, 100, 120]),              // from outside, on the right
            ([1950, 130, 40], [600, 125, 140])                // held low, tilted up
        ]
    }

    func testLeftIsLeftAndUpIsUp() throws {
        let c = camera([2000, 125, 160], [0, 125, 130], 26)
        let door = try marks(c, room.door)
        XCTAssertLessThan(door[0].x, door[1].x)
        XCTAssertLessThan(door[0].y, door[3].y)
        XCTAssertTrue(TruckPhoto.inOrder(door))
        // the front wall is seen inside the opening, and smaller
        let front = try marks(c, room.front)
        XCTAssertGreaterThan(front[0].x, door[0].x)
        XCTAssertLessThan(front[1].x, door[1].x)
    }

    func testTheCameraIsFoundFromTheDoor() throws {
        for (from, at) in views {
            let c = camera(from, at, 26)
            let fit = try XCTUnwrap(TruckPhoto.fit(room, width, height, 26, marks(c, room.door), nil))
            XCTAssertLessThan(fit.error, 1e-5)
            XCTAssertFalse(fit.poor)
            XCTAssertLessThan(try miss(c, fit.camera), 1)
        }
    }

    func testTheFrontWallTellsTheFocalLength() throws {
        for (from, at) in views {
            // the picture says nothing of its focal length, which is not the usual one
            let c = camera(from, at, 32)
            let fit = try XCTUnwrap(TruckPhoto.fit(room, width, height, nil, marks(c, room.door), marks(c, room.front)))
            XCTAssertLessThan(abs(fit.camera.focal / c.focal - 1), 0.05)
            XCTAssertLessThan(try miss(c, fit.camera), 40)
        }
    }

    func testSmallSlipsOfTheHandStaySmallWithTheFrontWall() throws {
        let slips: [Double] = [6, -5, 4, -6, -3, 5, 6, -4]
        for (from, at) in views {
            let c = camera(from, at, 26)
            var all = try marks(c, room.door + room.front)
            for i in 0..<8 {
                all[i].x += slips[i]
                all[i].y -= slips[(i + 3) % 8]
            }
            let fit = try XCTUnwrap(TruckPhoto.fit(room, width, height, 26, Array(all[0..<4]), Array(all[4..<8])))
            XCTAssertFalse(fit.poor)
            XCTAssertLessThan(try miss(c, fit.camera), 40)
        }
    }

    func testMarksThatAreNoOpeningAreRefused() throws {
        let c = camera(views[0].0, views[0].1, 26)
        var door = try marks(c, room.door)
        XCTAssertNil(TruckPhoto.fit(room, width, height, 26, Array(door.reversed()), nil))
        door.swapAt(0, 1)
        XCTAssertNil(TruckPhoto.fit(room, width, height, 26, door, nil))
        XCTAssertNil(TruckPhoto.fit(room, width, height, 26, [], nil))
        let same = [TruckPhoto.Spot](repeating: TruckPhoto.Spot(5, 5), count: 4)
        XCTAssertNil(TruckPhoto.fit(room, width, height, 26, same, nil))
    }

    func testACornerThatIsFarOffIsTold() throws {
        let c = camera(views[0].0, views[0].1, 26)
        var door = try marks(c, room.door)
        door[2].x -= 500
        if let fit = TruckPhoto.fit(room, width, height, 26, door, nil) {
            XCTAssertTrue(fit.poor)
        }
    }

    func testTheSidesOfABoxThatAreSeen() throws {
        let c = camera([2000, 125, 160], [0, 125, 130], 26)
        let low = TruckPhoto.faces(c, Coords.Box(0, 0, 0, 100, 60, 50))
        XCTAssertEqual(low.map { $0.side }, [.side, .top, .rear])
        let high = TruckPhoto.faces(c, Coords.Box(0, 100, 170, 100, 50, 50))
        XCTAssertEqual(high.map { $0.side }, [.other, .rear])
    }

    func testWhatPassesTheCameraIsCutOff() throws {
        // the camera inside the trailer: the floor runs on behind it
        let c = camera([800, 125, 160], [0, 125, 130], 26)
        XCTAssertNil(c.project([1000, 0, 0]))
        let floor = c.polygon([[0, 0, 0], [1600, 0, 0], [1600, 251, 0], [0, 251, 0]])
        XCTAssertEqual(floor.count, 4)
        XCTAssertTrue(floor.allSatisfy { $0.x.isFinite && $0.y.isFinite })
        XCTAssertTrue(c.polygon([[1000, 0, 0], [1000, 251, 0], [1000, 251, 200]]).isEmpty)
    }

    func testTheNearerBoxIsDrawnLater() throws {
        let c = camera([2000, 125, 160], [0, 125, 130], 26)
        let boxes = [Coords.Box(300, 0, 0, 100, 100, 100), Coords.Box(0, 0, 0, 100, 100, 100), Coords.Box(300, 0, 100, 100, 100, 100)]
        XCTAssertEqual(TruckPhoto.farFirst(c, boxes), [1, 0, 2])
    }

    func testTheRoomOfATruck() throws {
        XCTAssertNil(try TruckPhoto.Room.of(nil))
        let truck = PyDict()
        truck.put("length_cm", 600)
        truck.put("width_cm", 240)
        XCTAssertNil(try TruckPhoto.Room.of(truck))
        truck.put("height_cm", 250)
        let open = try XCTUnwrap(TruckPhoto.Room.of(truck))
        XCTAssertEqual(open.doorWidth, 240)
        XCTAssertEqual(open.doorHeight, 250)
        truck.put("door_width_cm", 200)
        let narrow = try XCTUnwrap(TruckPhoto.Room.of(truck))
        XCTAssertEqual(narrow.door[0], [600, 20, 250])
    }
}
