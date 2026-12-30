import Foundation

/**
 * What the loading-time estimate assumes. These are planning assumptions, not measurements.
 *
 * baseS       pick up, carry in, set down, per unit carried by hand
 * palletS     the same for a pallet or crate moved with a pallet jack or truck
 * walkMS      walking speed with freight, and back
 * stagingM    from the staging area to the trailer doors
 * liftS       extra for a unit set down above shoulder height
 * heavyKg     from this weight a unit is a two-person lift (or needs equipment)
 * loaders     people loading at the same time
 */
public final class HandlingRates: Hashable {
    public let baseS: Double
    public let palletS: Double
    public let walkMS: Double
    public let stagingM: Double
    public let liftS: Double
    public let liftAboveCm: Double
    public let heavyKg: Double
    public let heavyFactor: Double
    public let loaders: Int

    public init(_ baseS: Double, _ palletS: Double, _ walkMS: Double, _ stagingM: Double, _ liftS: Double,
                _ liftAboveCm: Double, _ heavyKg: Double, _ heavyFactor: Double, _ loaders: Int) {
        self.baseS = baseS
        self.palletS = palletS
        self.walkMS = walkMS
        self.stagingM = stagingM
        self.liftS = liftS
        self.liftAboveCm = liftAboveCm
        self.heavyKg = heavyKg
        self.heavyFactor = heavyFactor
        self.loaders = loaders
    }

    public convenience init() {
        self.init(35.0, 75.0, 1.0, 8.0, 12.0, 150.0, 25.0, 1.6, 1)
    }

    public func withBaseS(_ v: Double) -> HandlingRates {
        return HandlingRates(v, palletS, walkMS, stagingM, liftS, liftAboveCm, heavyKg, heavyFactor, loaders)
    }

    public func withPalletS(_ v: Double) -> HandlingRates {
        return HandlingRates(baseS, v, walkMS, stagingM, liftS, liftAboveCm, heavyKg, heavyFactor, loaders)
    }

    public func withWalkMS(_ v: Double) -> HandlingRates {
        return HandlingRates(baseS, palletS, v, stagingM, liftS, liftAboveCm, heavyKg, heavyFactor, loaders)
    }

    public func withStagingM(_ v: Double) -> HandlingRates {
        return HandlingRates(baseS, palletS, walkMS, v, liftS, liftAboveCm, heavyKg, heavyFactor, loaders)
    }

    public func withLiftS(_ v: Double) -> HandlingRates {
        return HandlingRates(baseS, palletS, walkMS, stagingM, v, liftAboveCm, heavyKg, heavyFactor, loaders)
    }

    public func withLiftAboveCm(_ v: Double) -> HandlingRates {
        return HandlingRates(baseS, palletS, walkMS, stagingM, liftS, v, heavyKg, heavyFactor, loaders)
    }

    public func withHeavyKg(_ v: Double) -> HandlingRates {
        return HandlingRates(baseS, palletS, walkMS, stagingM, liftS, liftAboveCm, v, heavyFactor, loaders)
    }

    public func withHeavyFactor(_ v: Double) -> HandlingRates {
        return HandlingRates(baseS, palletS, walkMS, stagingM, liftS, liftAboveCm, heavyKg, v, loaders)
    }

    public func withLoaders(_ v: Int) -> HandlingRates {
        return HandlingRates(baseS, palletS, walkMS, stagingM, liftS, liftAboveCm, heavyKg, heavyFactor, v)
    }

    // The equality of a Java record: field by field (the options compare their rates).
    public func equals(_ o: HandlingRates?) -> Bool {
        guard let r = o else {
            return false
        }
        if !(jCompare(baseS, r.baseS) == 0 && jCompare(palletS, r.palletS) == 0 && jCompare(walkMS, r.walkMS) == 0) {
            return false
        }
        if !(jCompare(stagingM, r.stagingM) == 0 && jCompare(liftS, r.liftS) == 0
                && jCompare(liftAboveCm, r.liftAboveCm) == 0) {
            return false
        }
        return jCompare(heavyKg, r.heavyKg) == 0 && jCompare(heavyFactor, r.heavyFactor) == 0 && loaders == r.loaders
    }

    // PORT: Java does not say what number a record's hashCode is; nothing depends on it.
    public func hashCode() -> Int {
        return jHash(jHashCode(baseS), jHashCode(palletS), jHashCode(walkMS), jHashCode(stagingM), jHashCode(liftS),
                jHashCode(liftAboveCm), jHashCode(heavyKg), jHashCode(heavyFactor), loaders)
    }

    public static func == (x: HandlingRates, y: HandlingRates) -> Bool {
        return x.equals(y)
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(hashCode())
    }
}
