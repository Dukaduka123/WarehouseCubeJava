import Foundation

/**
 * Rules and objective for one planning run.
 *
 * `PackOptions()` gives the defaults. Options with other values are made with
 * `builder()` or the `with...` methods; both check the values and refuse invalid
 * ones with an `IllegalArgumentException`. Fields changed directly are checked only when
 * `validate()` is called.
 */
public final class PackOptions: Hashable {

    /** Key of the stacking matrix: may freight of category `upper` rest on category `lower`? */
    public final class StackKey: Hashable {
        public let lower: String
        public let upper: String

        public init(_ lower: String, _ upper: String) {
            self.lower = lower
            self.upper = upper
        }

        // The equality of a Java record: field by field (it is the key of the stacking matrix).
        public func equals(_ o: StackKey?) -> Bool {
            guard let k = o else {
                return false
            }
            return lower == k.lower && upper == k.upper
        }

        // PORT: Java does not say what number a record's hashCode is; nothing depends on it.
        public func hashCode() -> Int {
            return jHash(lower.jHashCode(), upper.jHashCode())
        }

        public static func == (x: StackKey, y: StackKey) -> Bool {
            return x.equals(y)
        }

        public func hash(into hasher: inout Hasher) {
            hasher.combine(hashCode())
        }
    }

    /** A stretch of the trailer: from and to, in cm from the front wall. */
    public final class Span: Hashable {
        public let from: Double
        public let to: Double

        public init(_ from: Double, _ to: Double) {
            self.from = from
            self.to = to
        }

        // The equality of a Java record: field by field (the options compare their zones).
        public func equals(_ o: Span?) -> Bool {
            guard let s = o else {
                return false
            }
            return jCompare(from, s.from) == 0 && jCompare(to, s.to) == 0
        }

        // PORT: Java does not say what number a record's hashCode is; nothing depends on it.
        public func hashCode() -> Int {
            return jHash(jHashCode(from), jHashCode(to))
        }

        public static func == (x: Span, y: Span) -> Bool {
            return x.equals(y)
        }

        public func hash(into hasher: inout Hasher) {
            hasher.combine(hashCode())
        }
    }

    public var mode: String = "balanced"
    /** Share of the base that must rest on freight below. */
    public var minSupport: Double = 0.75
    /** The middle of the base must be over what holds it up. */
    public var requireCenteredSupport: Bool = true
    /** Every step needs a clear straight path from the doors. */
    public var enforceAccess: Bool = true
    /** How far a loader may reach over product (cm). Null = not limited. */
    public var reachLimit: Double? = 60.0
    /** Clear floor a loader needs to stand in (cm). */
    public var walkWidth: Double = 60.0
    /** A unit may weigh at most this many times each unit it rests on. Null = no guard. */
    public var weightGuardRatio: Double? = 1.5
    /** Wanted centre of gravity along the trailer (share of its length). */
    public var cogTarget: Double = 0.5
    /** Null: only in "delivery_stop" mode. */
    public var enforceStopOrder: Bool? = nil
    /** Seconds available for trying variants. */
    public var timeLimit: Double = 10.0
    public var maxAlternatives: Int = 5
    /** Restrict the item orderings that are tried. */
    public var strategies: JList<String>? = nil
    /** Free-standing stack: height may be this many times its base (reported, not enforced). */
    public var tipFreeRatio: Double = 2.0
    /** Stack held on one side (reported, not enforced). */
    public var tipLeanRatio: Double = 4.0
    /** (lower category, upper category) -> may the upper rest directly on the lower? "*" = any. */
    public var stackMatrix: JMap<StackKey, Bool> = JMap<StackKey, Bool>()
    public var segregation: JList<Segregation> = JList<Segregation>()
    /** name -> (from, to) cm from the front wall */
    public var zones: JMap<String, Span> = JMap<String, Span>()
    /** category -> zone (an item's own zone wins) */
    public var categoryZones: JMap<String, String> = JMap<String, String>()
    /** category -> equipment it may ride in */
    public var equipmentRules: JMap<String, JList<String>> = JMap<String, JList<String>>()
    /** Every unit of a group goes on this trailer, or none of it does. */
    public var keepGroups: Bool = false
    /** Groups that may be split all the same (someone allowed it). */
    public var splitGroups: JSet<String> = JSet<String>()
    public var sets: JList<ProductSet> = JList<ProductSet>()
    public var handling: HandlingRates = HandlingRates()

    /** The default rules. */
    public init() {
    }

    public static func builder() -> Builder {
        return Builder(PackOptions())
    }

    /** A builder that starts from these options. */
    public func toBuilder() -> Builder {
        return Builder(copy())
    }

    /** Collects values; `build()` checks them all at once. */
    public final class Builder {
        private var o: PackOptions

        // PORT: private in Java, where the class around it may still call it; in Swift that is `fileprivate`.
        fileprivate init(_ o: PackOptions) {
            self.o = o
        }

        @discardableResult
        public func mode(_ v: String) -> Builder {
            o.mode = v
            return self
        }

        @discardableResult
        public func minSupport(_ v: Double) -> Builder {
            o.minSupport = v
            return self
        }

        @discardableResult
        public func requireCenteredSupport(_ v: Bool) -> Builder {
            o.requireCenteredSupport = v
            return self
        }

        @discardableResult
        public func enforceAccess(_ v: Bool) -> Builder {
            o.enforceAccess = v
            return self
        }

        @discardableResult
        public func reachLimit(_ v: Double?) -> Builder {
            o.reachLimit = v
            return self
        }

        @discardableResult
        public func walkWidth(_ v: Double) -> Builder {
            o.walkWidth = v
            return self
        }

        @discardableResult
        public func weightGuardRatio(_ v: Double?) -> Builder {
            o.weightGuardRatio = v
            return self
        }

        @discardableResult
        public func cogTarget(_ v: Double) -> Builder {
            o.cogTarget = v
            return self
        }

        @discardableResult
        public func enforceStopOrder(_ v: Bool?) -> Builder {
            o.enforceStopOrder = v
            return self
        }

        @discardableResult
        public func timeLimit(_ v: Double) -> Builder {
            o.timeLimit = v
            return self
        }

        @discardableResult
        public func maxAlternatives(_ v: Int) -> Builder {
            o.maxAlternatives = v
            return self
        }

        @discardableResult
        public func strategies(_ v: JList<String>?) -> Builder {
            o.strategies = v
            return self
        }

        @discardableResult
        public func tipFreeRatio(_ v: Double) -> Builder {
            o.tipFreeRatio = v
            return self
        }

        @discardableResult
        public func tipLeanRatio(_ v: Double) -> Builder {
            o.tipLeanRatio = v
            return self
        }

        @discardableResult
        public func stackMatrix(_ v: JMap<StackKey, Bool>) -> Builder {
            o.stackMatrix = v
            return self
        }

        @discardableResult
        public func segregation(_ v: JList<Segregation>) -> Builder {
            o.segregation = v
            return self
        }

        @discardableResult
        public func zones(_ v: JMap<String, Span>) -> Builder {
            o.zones = v
            return self
        }

        @discardableResult
        public func categoryZones(_ v: JMap<String, String>) -> Builder {
            o.categoryZones = v
            return self
        }

        @discardableResult
        public func equipmentRules(_ v: JMap<String, JList<String>>) -> Builder {
            o.equipmentRules = v
            return self
        }

        @discardableResult
        public func keepGroups(_ v: Bool) -> Builder {
            o.keepGroups = v
            return self
        }

        @discardableResult
        public func splitGroups(_ v: JSet<String>) -> Builder {
            o.splitGroups = v
            return self
        }

        @discardableResult
        public func sets(_ v: JList<ProductSet>) -> Builder {
            o.sets = v
            return self
        }

        @discardableResult
        public func handling(_ v: HandlingRates) -> Builder {
            o.handling = v
            return self
        }

        public func build() throws -> PackOptions {
            let out = o.copy()
            try out.validate()
            return out
        }
    }

    /** Refuses values that make no sense, with the reason. */
    public func validate() throws {
        if !Models.MODES.contains(mode) {
            throw IllegalArgumentException("Unknown optimization mode '" + mode + "'. Expected one of "
                    + Models.quotedTuple(Models.MODES) + ".")
        }
        if !(0.0 < minSupport && minSupport <= 1.0) {
            throw IllegalArgumentException("min_support must be greater than 0 and at most 1.")
        }
        if reachLimit != nil && reachLimit! < 0 {
            throw IllegalArgumentException("reach_limit cannot be negative.")
        }
        if weightGuardRatio != nil && weightGuardRatio! <= 0 {
            throw IllegalArgumentException("weight_guard_ratio must be positive.")
        }
        if !(0.0 <= cogTarget && cogTarget <= 1.0) {
            throw IllegalArgumentException("cog_target must be between 0 and 1.")
        }
        for rule in segregation {
            if rule.kind != "trailer" && rule.kind != "distance" {
                throw IllegalArgumentException("Unknown segregation kind " + Models.quoted(rule.kind) + ".")
            }
            if rule.distance < 0 {
                throw IllegalArgumentException("A separation distance cannot be negative.")
            }
        }
        for e in zones.entrySet() {
            let start: Double = e.value.from
            let end: Double = e.value.to
            if !(0 <= start && start < end) {
                throw IllegalArgumentException("Loading zone " + Models.quoted(e.key)
                        + " must run from a smaller to a larger distance.")
            }
        }
        let inASet = JSet<String>()
        for s in sets {
            var short_: Bool = s.parts.isEmpty()
            for part in s.parts {
                if part.units < 1 {
                    short_ = true
                }
            }
            if short_ {
                throw IllegalArgumentException("Product set " + Models.quoted(s.name)
                        + " needs at least one item, each with a quantity of 1 or more.")
            }
            let ids = JSet<String>()
            var shared = false
            for part in s.parts {
                ids.add(part.itemId)
                if inASet.contains(part.itemId) {
                    shared = true
                }
            }
            if ids.size() != s.parts.size() || shared {
                throw IllegalArgumentException("Product set " + Models.quoted(s.name)
                        + ": an item can be part of one set only, and once.")
            }
            inASet.addAll(ids)
        }
    }

    /** Is any plan-wide stacking, segregation or zone rule in force? */
    public func hasRules() -> Bool {
        return !stackMatrix.isEmpty() || !segregation.isEmpty() || !zones.isEmpty() || !equipmentRules.isEmpty()
    }

    /**
     * May freight of category `upper` rest directly on freight of category `lower`?
     * The most specific rule wins; with no rule it may.
     */
    public func mayStack(_ lower: String, _ upper: String) -> Bool {
        let m = stackMatrix
        if m.isEmpty() {
            return true
        }
        var v: Bool? = m.get(StackKey(lower, upper))
        if v == nil {
            v = m.get(StackKey(lower, Models.ANY))
        }
        if v == nil {
            v = m.get(StackKey(Models.ANY, upper))
        }
        if v == nil {
            v = m.get(StackKey(Models.ANY, Models.ANY))
        }
        return v == nil || v!
    }

    /** The loading zone an item belongs in: its own, else the zone of its category, else "". */
    public func zoneOf(_ item: ItemType) -> String {
        if item.zone != nil && !item.zone!.isEmpty {
            return item.zone!
        }
        // PORT: a category that is null is no key of the map: the default
        if item.category == nil {
            return ""
        }
        return categoryZones.getOrDefault(item.category!, "")
    }

    public func stopOrder() -> Bool {
        if enforceStopOrder == nil {
            return mode == "delivery_stop"
        }
        return enforceStopOrder!
    }

    /** The rules of the first engine version: geometry and 75% support only. */
    public static func legacy() throws -> PackOptions {
        return try builder().mode("max_volume").requireCenteredSupport(false).enforceAccess(false).reachLimit(nil)
                .weightGuardRatio(nil).build()
    }

    /** A copy with the same values (maps and lists are shared). */
    public func copy() -> PackOptions {
        let o = PackOptions()
        o.mode = mode
        o.minSupport = minSupport
        o.requireCenteredSupport = requireCenteredSupport
        o.enforceAccess = enforceAccess
        o.reachLimit = reachLimit
        o.walkWidth = walkWidth
        o.weightGuardRatio = weightGuardRatio
        o.cogTarget = cogTarget
        o.enforceStopOrder = enforceStopOrder
        o.timeLimit = timeLimit
        o.maxAlternatives = maxAlternatives
        o.strategies = strategies
        o.tipFreeRatio = tipFreeRatio
        o.tipLeanRatio = tipLeanRatio
        o.stackMatrix = stackMatrix
        o.segregation = segregation
        o.zones = zones
        o.categoryZones = categoryZones
        o.equipmentRules = equipmentRules
        o.keepGroups = keepGroups
        o.splitGroups = splitGroups
        o.sets = sets
        o.handling = handling
        return o
    }

    public func withMode(_ v: String) throws -> PackOptions {
        let o = copy()
        o.mode = v
        try o.validate()
        return o
    }

    public func withMinSupport(_ v: Double) throws -> PackOptions {
        let o = copy()
        o.minSupport = v
        try o.validate()
        return o
    }

    public func withRequireCenteredSupport(_ v: Bool) throws -> PackOptions {
        let o = copy()
        o.requireCenteredSupport = v
        try o.validate()
        return o
    }

    public func withEnforceAccess(_ v: Bool) throws -> PackOptions {
        let o = copy()
        o.enforceAccess = v
        try o.validate()
        return o
    }

    public func withReachLimit(_ v: Double?) throws -> PackOptions {
        let o = copy()
        o.reachLimit = v
        try o.validate()
        return o
    }

    public func withWalkWidth(_ v: Double) throws -> PackOptions {
        let o = copy()
        o.walkWidth = v
        try o.validate()
        return o
    }

    public func withWeightGuardRatio(_ v: Double?) throws -> PackOptions {
        let o = copy()
        o.weightGuardRatio = v
        try o.validate()
        return o
    }

    public func withCogTarget(_ v: Double) throws -> PackOptions {
        let o = copy()
        o.cogTarget = v
        try o.validate()
        return o
    }

    public func withEnforceStopOrder(_ v: Bool?) throws -> PackOptions {
        let o = copy()
        o.enforceStopOrder = v
        try o.validate()
        return o
    }

    public func withTimeLimit(_ v: Double) throws -> PackOptions {
        let o = copy()
        o.timeLimit = v
        try o.validate()
        return o
    }

    public func withMaxAlternatives(_ v: Int) throws -> PackOptions {
        let o = copy()
        o.maxAlternatives = v
        try o.validate()
        return o
    }

    public func withStrategies(_ v: JList<String>?) throws -> PackOptions {
        let o = copy()
        o.strategies = v
        try o.validate()
        return o
    }

    public func withTipFreeRatio(_ v: Double) throws -> PackOptions {
        let o = copy()
        o.tipFreeRatio = v
        try o.validate()
        return o
    }

    public func withTipLeanRatio(_ v: Double) throws -> PackOptions {
        let o = copy()
        o.tipLeanRatio = v
        try o.validate()
        return o
    }

    public func withStackMatrix(_ v: JMap<StackKey, Bool>) throws -> PackOptions {
        let o = copy()
        o.stackMatrix = v
        try o.validate()
        return o
    }

    public func withSegregation(_ v: JList<Segregation>) throws -> PackOptions {
        let o = copy()
        o.segregation = v
        try o.validate()
        return o
    }

    public func withZones(_ v: JMap<String, Span>) throws -> PackOptions {
        let o = copy()
        o.zones = v
        try o.validate()
        return o
    }

    public func withCategoryZones(_ v: JMap<String, String>) throws -> PackOptions {
        let o = copy()
        o.categoryZones = v
        try o.validate()
        return o
    }

    public func withEquipmentRules(_ v: JMap<String, JList<String>>) throws -> PackOptions {
        let o = copy()
        o.equipmentRules = v
        try o.validate()
        return o
    }

    public func withKeepGroups(_ v: Bool) throws -> PackOptions {
        let o = copy()
        o.keepGroups = v
        try o.validate()
        return o
    }

    public func withSplitGroups(_ v: JSet<String>) throws -> PackOptions {
        let o = copy()
        o.splitGroups = v
        try o.validate()
        return o
    }

    public func withSets(_ v: JList<ProductSet>) throws -> PackOptions {
        let o = copy()
        o.sets = v
        try o.validate()
        return o
    }

    public func withHandling(_ v: HandlingRates) throws -> PackOptions {
        let o = copy()
        o.handling = v
        try o.validate()
        return o
    }

    public func equals(_ x: PackOptions?) -> Bool {
        guard let o = x else {
            return false
        }
        if !(mode == o.mode && minSupport == o.minSupport) {
            return false
        }
        if !(requireCenteredSupport == o.requireCenteredSupport && enforceAccess == o.enforceAccess) {
            return false
        }
        if !(optionsSameBoxed(reachLimit, o.reachLimit) && walkWidth == o.walkWidth) {
            return false
        }
        if !(optionsSameBoxed(weightGuardRatio, o.weightGuardRatio) && cogTarget == o.cogTarget) {
            return false
        }
        if !(enforceStopOrder == o.enforceStopOrder && timeLimit == o.timeLimit) {
            return false
        }
        if !(maxAlternatives == o.maxAlternatives && optionsSameTexts(strategies, o.strategies)) {
            return false
        }
        if !(tipFreeRatio == o.tipFreeRatio && tipLeanRatio == o.tipLeanRatio) {
            return false
        }
        if !(optionsSameMap(stackMatrix, o.stackMatrix) && segregation.equals(o.segregation)) {
            return false
        }
        if !(optionsSameMap(zones, o.zones) && optionsSameMap(categoryZones, o.categoryZones)) {
            return false
        }
        if !(optionsSameMap(equipmentRules, o.equipmentRules) && keepGroups == o.keepGroups) {
            return false
        }
        if !(splitGroups.equals(o.splitGroups) && sets.equals(o.sets)) {
            return false
        }
        return handling.equals(o.handling)
    }

    public func hashCode() -> Int {
        let reachHash: Int = reachLimit == nil ? 0 : jHashCode(reachLimit!)
        return jHash(mode.jHashCode(), jHashCode(minSupport), jHashCode(enforceAccess), reachHash,
                jHashCode(timeLimit), maxAlternatives)
    }

    public func toString() -> String {
        var s: String = "PackOptions(mode=" + mode + ", minSupport=" + jStr(minSupport)
        s += ", enforceAccess=" + (enforceAccess ? "true" : "false")
        s += ", reachLimit=" + (reachLimit == nil ? "null" : jStr(reachLimit!))
        s += ", timeLimit=" + jStr(timeLimit) + ")"
        return s
    }

    public static func == (a: PackOptions, b: PackOptions) -> Bool {
        return a.equals(b)
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(hashCode())
    }
}

// PORT: helper. Java's `Objects.equals` of two `Double` objects: both null, or the same number by
// its bits (not-a-number equals itself, 0.0 is not -0.0).
private func optionsSameBoxed(_ a: Double?, _ b: Double?) -> Bool {
    guard let x = a else {
        return b == nil
    }
    guard let y = b else {
        return false
    }
    return x.bitPattern == y.bitPattern || (x.isNaN && y.isNaN)
}

// PORT: helper. Java's `Objects.equals` of two lists of texts, either of which may be null.
private func optionsSameTexts(_ a: JList<String>?, _ b: JList<String>?) -> Bool {
    guard let x = a else {
        return b == nil
    }
    guard let y = b else {
        return false
    }
    return x.equals(y)
}

// PORT: helper. Java's `Map.equals`: the same keys with equal values, whatever the order.
private func optionsSameMap<K: Hashable, V: Equatable>(_ a: JMap<K, V>, _ b: JMap<K, V>) -> Bool {
    if a.size() != b.size() {
        return false
    }
    for e in a.entrySet() {
        guard let other = b.get(e.key) else {
            return false
        }
        if !(e.value == other) {
            return false
        }
    }
    return true
}
