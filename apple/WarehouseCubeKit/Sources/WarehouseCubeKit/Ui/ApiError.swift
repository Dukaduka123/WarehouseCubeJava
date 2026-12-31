import Foundation

/** A failure the backend reported (`ok: false`) or a failure to reach it. The message is for the user. */
public final class ApiError: JException {
    private let called: String

    public init(_ method: String, _ message: String?) {
        called = method
        super.init(message, nil)
    }

    /** The method of the contract that failed. */
    public func method() -> String {
        return called
    }
}
