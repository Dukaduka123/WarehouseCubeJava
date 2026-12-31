import Foundation

/**
 * The running optimization. The id is empty until the backend has answered the start.
 *
 * status: the last `job_status` answer, or null before the first one
 * replacePlanId: "Re-optimize the rest": the plan whose place the result takes, or null
 * cancelling: the user asked to stop and the backend has not finished yet
 */
public final class Job {
    public let id: String
    public let status: PyDict?
    public let replacePlanId: String?
    public let cancelling: Bool

    public init(_ id: String, _ status: PyDict?, _ replacePlanId: String?, _ cancelling: Bool) {
        self.id = id
        self.status = status
        self.replacePlanId = replacePlanId
        self.cancelling = cancelling
    }

    public func withStatus(_ s: PyDict?) -> Job {
        return Job(id, s, replacePlanId, cancelling)
    }

    public func withCancelling(_ c: Bool) -> Job {
        return Job(id, status, replacePlanId, c)
    }
}
