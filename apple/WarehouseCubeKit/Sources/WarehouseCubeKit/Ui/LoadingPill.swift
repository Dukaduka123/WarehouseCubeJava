import Foundation

/** The loading status of a pallet: Not Ready, Ready to Load, Assigned, Loaded or Exception. */
public enum LoadingPill {

    /** The tone of a status (`not_ready`, `ready`, `assigned`, `loaded`, `exception`). */
    public static func tone(_ status: String?) -> Tone {
        guard let s = status else {
            return Tone.NEUTRAL
        }
        return WhLabels.LOADING_TONE.get(s) ?? Tone.NEUTRAL
    }

    /** The words of a status; empty for one that is not known. */
    public static func text(_ status: String?) -> String {
        guard let s = status else {
            return ""
        }
        return WhLabels.LOADING_LABEL.get(s) ?? ""
    }
}
