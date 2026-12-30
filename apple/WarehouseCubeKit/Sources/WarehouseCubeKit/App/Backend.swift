import Foundation

/**
 * The single entry point between the interface and everything behind it.
 *
 * A call names a method of the API contract and passes its parameters as a JSON object;
 * the answer is a JSON object that always has `"ok"`: true with the result's fields, or
 * false with `"error"` (a message for the user). A call never throws. Calls may block
 * (reading a file, building a report) and are made off the interface thread.
 */
public protocol Backend: AnyObject {
    func call(_ method: String?, _ paramsJson: String?) -> String
}
