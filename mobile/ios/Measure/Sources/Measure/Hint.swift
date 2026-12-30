import Foundation

/** What the user is told to do next, in the words shown on the camera. */
public enum Hint: CaseIterable {
    case start
    case aim
    case closer
    case farther
    case topAndSides
    case around
    case light
    case steady
    case slower
    case wholeTop
    case notABox
    case tooSmall
    case tooLarge
    case unreliable
    case done

    public var text: String {
        switch self {
        case .start:
            return "Move the phone slowly from side to side"
        case .aim:
            return "Aim at the top of the box"
        case .closer:
            return "Move closer"
        case .farther:
            return "Move farther away"
        case .topAndSides:
            return "Show the top and two sides of the box"
        case .around:
            return "Move slowly around the box"
        case .light:
            return "Improve lighting"
        case .steady:
            return "Hold steady"
        case .slower:
            return "Move more slowly"
        case .wholeTop:
            return "Part of the box is hidden. Show its whole top"
        case .notABox:
            return "No flat, level top here. Aim at the top of a box"
        case .tooSmall:
            return "This is too small to measure"
        case .tooLarge:
            return "This is too large to measure"
        case .unreliable:
            return "The measurement is not reliable. Scan again"
        case .done:
            return "Measurement complete"
        }
    }
}
