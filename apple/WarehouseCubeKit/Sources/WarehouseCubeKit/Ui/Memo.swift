import Foundation

/**
 * Remembers what each part of a screen was last built from, so that a part is built again
 * only when what it shows is another value: `if try memo.changed("header", a, b) { rebuild }`.
 */
public final class Memo {
    private let last = JMap<String, PyList>()

    public init() {
    }

    /** Did the values of this part change since the last call (or is this the first)? Remembers the new values. */
    @discardableResult
    public func changed(_ part: String, _ values: Any?...) throws -> Bool {
        let now = PyList(values)
        guard let before = last.put(part, now) else {
            return true
        }
        return try !Watch.same(before, now)
    }

    /** Forget a part: the next call for it says "changed". */
    public func forget(_ part: String) {
        last.remove(part)
    }
}
