import Foundation

/**
 * The feature points of an AR session gathered over many frames: for a phone that gives no
 * depth image. The session numbers its points, and a point seen again replaces what was known of
 * it, so the map holds each point once, at its latest and best position.
 *
 * Java keeps the points in a LinkedHashMap in the order of their last use. Here that is a
 * dictionary from a point's number to its slot, and the slots are chained from the one that was
 * used longest ago to the one used last.
 */
public final class SparseMap {
    private let capacity: Int
    private var slotOf: [Int: Int] = [:]
    private var idOf: [Int] = []
    private var data: [Float] = []            // four numbers per slot
    private var before: [Int] = []
    private var after: [Int] = []
    private var freeSlots: [Int] = []
    private var eldest: Int = -1
    private var newest: Int = -1
    private var held: Int = 0

    public init(_ capacity: Int) {
        self.capacity = capacity
    }

    public func clear() {
        slotOf.removeAll()
        idOf.removeAll()
        data.removeAll()
        before.removeAll()
        after.removeAll()
        freeSlots.removeAll()
        eldest = -1
        newest = -1
        held = 0
    }

    public func size() -> Int {
        return held
    }

    private func unlink(_ slot: Int) {
        let b: Int = before[slot]
        let a: Int = after[slot]
        if b >= 0 {
            after[b] = a
        } else {
            eldest = a
        }
        if a >= 0 {
            before[a] = b
        } else {
            newest = b
        }
        before[slot] = -1
        after[slot] = -1
    }

    private func linkLast(_ slot: Int) {
        before[slot] = newest
        after[slot] = -1
        if newest >= 0 {
            after[newest] = slot
        } else {
            eldest = slot
        }
        newest = slot
    }

    /** `xyzc`: x, y, z and confidence (0..1) of `count` points, four numbers each; `ids`: their numbers. */
    public func update(_ ids: [Int], _ xyzc: [Float], _ count: Int) {
        var i = 0
        while i < count {
            let id: Int = ids[i]
            var slot: Int = -1
            if let known = slotOf[id] {
                slot = known
                if newest != slot {
                    unlink(slot)
                    linkLast(slot)
                }
            } else {
                if let free = freeSlots.popLast() {
                    slot = free
                    idOf[slot] = id
                    data[4 * slot] = 0
                    data[4 * slot + 1] = 0
                    data[4 * slot + 2] = 0
                    data[4 * slot + 3] = 0
                } else {
                    slot = idOf.count
                    idOf.append(id)
                    data.append(0)
                    data.append(0)
                    data.append(0)
                    data.append(0)
                    before.append(-1)
                    after.append(-1)
                }
                linkLast(slot)
                slotOf[id] = slot
                held += 1
            }
            data[4 * slot] = xyzc[4 * i]
            data[4 * slot + 1] = xyzc[4 * i + 1]
            data[4 * slot + 2] = xyzc[4 * i + 2]
            data[4 * slot + 3] = xyzc[4 * i + 3]
            i += 1
        }
        while held > capacity && eldest >= 0 {
            let slot: Int = eldest
            unlink(slot)
            slotOf.removeValue(forKey: idOf[slot])
            freeSlots.append(slot)
            held -= 1
        }
    }

    /** The points with at least `minConfidence` as a cloud seen from `camera`. */
    public func fill(_ out: PointCloud, _ camera: [Double], _ minConfidence: Double) {
        out.clear()
        out.angularSpacing = 0
        out.camera[0] = camera[0]
        out.camera[1] = camera[1]
        out.camera[2] = camera[2]
        var slot: Int = eldest
        while slot >= 0 {
            let at: Int = 4 * slot
            let conf: Float = data[at + 3]
            if Double(conf) >= minConfidence {
                out.add(Double(data[at]), Double(data[at + 1]), Double(data[at + 2]), conf, false)
            }
            slot = after[slot]
        }
    }
}
