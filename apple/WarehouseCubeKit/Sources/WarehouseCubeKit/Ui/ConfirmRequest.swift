import Foundation

/**
 * A question the one confirmation dialog shows. See `Store.ask`.
 *
 * description: more words under the title, or null
 * confirm: the text of the confirming button, or null for "Confirm"
 * destructive: the confirming button is shown as dangerous
 * resolve: settled with the answer
 */
public final class ConfirmRequest {
    public let title: String
    public let description: String?
    public let confirm: String?
    public let destructive: Bool
    public let resolve: Promise<Bool>

    public init(_ title: String, _ description: String?, _ confirm: String?, _ destructive: Bool, _ resolve: Promise<Bool>) {
        self.title = title
        self.description = description
        self.confirm = confirm
        self.destructive = destructive
        self.resolve = resolve
    }
}
