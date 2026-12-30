import Foundation

/**
 * Two freight categories that must be kept apart.
 *
 * kind "trailer": never in the same trailer.
 * kind "distance": at least `distance` cm of clear space between them, measured along the
 * trailer or across it (so they are never stacked on each other either).
 */
public final class Segregation: Hashable {
    public let a: String
    public let b: String
    public let kind: String
    public let distance: Double

    public init(_ a: String, _ b: String, _ kind: String, _ distance: Double) {
        self.a = a
        self.b = b
        self.kind = kind
        self.distance = distance
    }

    /** Never in the same trailer. */
    public convenience init(_ a: String, _ b: String) {
        self.init(a, b, "trailer", 0.0)
    }

    public convenience init(_ a: String, _ b: String, _ kind: String) {
        self.init(a, b, kind, 0.0)
    }

    public func withA(_ v: String) -> Segregation {
        return Segregation(v, b, kind, distance)
    }

    public func withB(_ v: String) -> Segregation {
        return Segregation(a, v, kind, distance)
    }

    public func withKind(_ v: String) -> Segregation {
        return Segregation(a, b, v, distance)
    }

    public func withDistance(_ v: Double) -> Segregation {
        return Segregation(a, b, kind, v)
    }

    // The equality of a Java record: field by field (the options compare their lists of rules).
    public func equals(_ o: Segregation?) -> Bool {
        guard let s = o else {
            return false
        }
        return a == s.a && b == s.b && kind == s.kind && jCompare(distance, s.distance) == 0
    }

    // PORT: Java does not say what number a record's hashCode is; nothing depends on it.
    public func hashCode() -> Int {
        return jHash(a.jHashCode(), b.jHashCode(), kind.jHashCode(), jHashCode(distance))
    }

    public static func == (x: Segregation, y: Segregation) -> Bool {
        return x.equals(y)
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(hashCode())
    }
}
