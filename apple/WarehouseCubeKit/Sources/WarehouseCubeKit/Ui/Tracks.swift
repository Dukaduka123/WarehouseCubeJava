import Foundation

/**
 * Column widths of a table whose rows are laid out one by one.
 *
 * A track is either fixed (`px`) or flexible (`flex`): a flexible track is at least its minimum
 * wide and shares the room that is left with the other flexible tracks in proportion to its weight.
 */
public enum Tracks {
    /** One column: at least `min` points wide; with a weight above 0 it takes a share of the free room. */
    public struct Track: Hashable {
        public let min: Double
        public let weight: Double

        public init(_ min: Double, _ weight: Double) {
            self.min = min
            self.weight = weight
        }
    }

    /** A column of exactly this width. */
    public static func px(_ width: Double) -> Track {
        return Track(width, 0)
    }

    /** A column of at least `min` points that takes `weight` shares of the free room. */
    public static func flex(_ min: Double, _ weight: Double) -> Track {
        return Track(min, weight)
    }

    /** The narrowest the columns get together. */
    public static func minWidth(_ tracks: JList<Track>) -> Double {
        var sum: Double = 0
        for t in tracks {
            sum += t.min
        }
        return sum
    }

    /**
     * The width of every column for a row of the given width. Fixed columns keep their width.
     * The rest of the row is shared among the flexible columns by weight; a column whose share
     * would be under its minimum gets its minimum, and the others share what is left. A row
     * narrower than all minimums together gives every column its minimum.
     */
    public static func resolve(_ tracks: JList<Track>, _ width: Double) -> [Double] {
        let all: [Track] = tracks.a
        let n: Int = all.count
        var out = [Double](repeating: 0, count: n)
        var frozen = [Bool](repeating: false, count: n)
        var left: Double = width
        var weights: Double = 0
        for i in 0..<n {
            let t: Track = all[i]
            if t.weight <= 0 {
                out[i] = t.min
                frozen[i] = true
                left -= t.min
            } else {
                weights += t.weight
            }
        }
        var again = true
        while again && weights > 0 {
            again = false
            let share: Double = jMax(0, left) / weights
            for i in 0..<n {
                let t: Track = all[i]
                if !frozen[i] && t.weight * share < t.min {
                    out[i] = t.min
                    frozen[i] = true
                    left -= t.min
                    weights -= t.weight
                    again = true
                }
            }
            if !again {
                for i in 0..<n where !frozen[i] {
                    out[i] = all[i].weight * share
                }
            }
        }
        return out
    }
}
