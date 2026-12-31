import Foundation

/** The backend's refusal to work out the pallet figures, as a red notice. It takes no room while there is none. */
public enum WhError {
    /** The heading of the notice. */
    public static let TITLE = "The pallet figures could not be worked out"
    public static let TONE = Tone.DANGER

    /** Is the notice shown: `AppState.whError` is there and not empty. */
    public static func shown(_ error: String?) -> Bool {
        guard let e = error else {
            return false
        }
        return !e.isEmpty
    }
}
