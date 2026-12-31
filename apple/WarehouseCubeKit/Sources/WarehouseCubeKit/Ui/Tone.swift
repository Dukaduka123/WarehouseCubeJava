import Foundation

/** The mood of a pill or a callout. Status is never colour alone: a tone brings its icon. (Java: `ui.kit.Tone`, without its icons and style classes.) */
public enum Tone: CaseIterable {
    case NEUTRAL
    case INFO
    case SUCCESS
    case WARNING
    case DANGER

    /** The name of the tone as it is written in the program. */
    public func name() -> String {
        switch self {
        case .NEUTRAL:
            return "NEUTRAL"
        case .INFO:
            return "INFO"
        case .SUCCESS:
            return "SUCCESS"
        case .WARNING:
            return "WARNING"
        case .DANGER:
            return "DANGER"
        }
    }

    /** The tone for a name ("warning"); neutral for anything unknown. */
    public static func of(_ name: String?) -> Tone {
        if let wanted = name {
            for t in Tone.allCases {
                if t.name().jEqualsIgnoreCase(wanted) {
                    return t
                }
            }
        }
        return Tone.NEUTRAL
    }
}
