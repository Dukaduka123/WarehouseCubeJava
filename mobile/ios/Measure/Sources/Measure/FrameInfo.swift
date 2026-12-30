import Foundation

/** The conditions one camera frame was taken under, as the AR session reports them. */
public final class FrameInfo {
    /** Why the AR session lost track of the phone's position. */
    public enum Trouble: CaseIterable {
        case none
        case dark
        case fast
        case featureless
        case other
    }

    /** False while the AR session does not know where the phone is: nothing is measured then. */
    public var tracking: Bool = true
    public var trouble: Trouble = Trouble.none
    /** True while the session has given no depth yet: a phone that works depth out from motion needs the user to move first. */
    public var waiting: Bool = false
    /** The brightness of the camera image, 0..1; NaN when it is not known. */
    public var light: Double = Double.nan
    /** How fast the phone moves (m/s) and turns (rad/s); NaN before two frames were seen. */
    public var speed: Double = Double.nan
    public var turn: Double = Double.nan

    public init() {
    }
}
