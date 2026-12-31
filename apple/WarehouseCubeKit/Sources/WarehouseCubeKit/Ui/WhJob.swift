import Foundation

/**
 * The running pallet calculation: a loading plan (`load_plan`) or a consolidation
 * (`consolidate`). The id is empty until the backend has answered the start.
 */
public final class WhJob {
    public let id: String
    public let kind: String
    public let status: PyDict?
    public let cancelling: Bool

    public init(_ id: String, _ kind: String, _ status: PyDict?, _ cancelling: Bool) {
        self.id = id
        self.kind = kind
        self.status = status
        self.cancelling = cancelling
    }

    public func withStatus(_ s: PyDict?) -> WhJob {
        return WhJob(id, kind, s, cancelling)
    }

    public func withCancelling(_ c: Bool) -> WhJob {
        return WhJob(id, kind, status, c)
    }
}
