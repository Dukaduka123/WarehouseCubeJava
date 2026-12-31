import Foundation

/** The packing status of a line, an order or a pallet: "Packed" in green, "In Packing" in amber. */
public enum PackingPill {

    /** The tone of a status (`packed` or `in_packing`). */
    public static func tone(_ status: String?) -> Tone {
        return status == "packed" ? Tone.SUCCESS : Tone.WARNING
    }

    /** The words of a status; empty for one that is not known. */
    public static func text(_ status: String?) -> String {
        guard let s = status else {
            return ""
        }
        return WhLabels.PACKING_LABEL.get(s) ?? ""
    }
}
