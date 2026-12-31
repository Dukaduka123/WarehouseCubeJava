import Foundation

/**
 * Of Java's `Watch` (which draws a screen again when the state changed) the comparison: two sets
 * of values are the same when their texts, numbers and booleans have the same value and their
 * documents are the very same objects.
 */
public enum Watch {

    /** Are two lists of values the same: each pair the same value, or the same document. */
    public static func same(_ a: PyList, _ b: PyList) throws -> Bool {
        if a.length != b.length {
            return false
        }
        for i in 0..<a.length {
            let equal: Bool = try sameValue(a[i], b[i])
            if !equal {
                return false
            }
        }
        return true
    }

    private static func sameValue(_ a: Any?, _ b: Any?) throws -> Bool {
        guard let x = jValue(a) else {
            return jValue(b) == nil
        }
        guard let y = jValue(b) else {
            return false
        }
        if type(of: x) is AnyClass && type(of: y) is AnyClass && (x as AnyObject) === (y as AnyObject) {
            return true
        }
        if try Docs.same(x, y) {
            return true
        }
        // PORT: Java's `a instanceof Record && a.equals(b)`: a record that can be compared is `Hashable` here
        if let p = x as? AnyHashable, let q = y as? AnyHashable {
            return p == q
        }
        return false
    }
}
