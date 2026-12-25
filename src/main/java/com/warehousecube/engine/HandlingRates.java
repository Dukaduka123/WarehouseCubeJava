package com.warehousecube.engine;

/**
 * What the loading-time estimate assumes. These are planning assumptions, not measurements.
 *
 * @param baseS       pick up, carry in, set down, per unit carried by hand
 * @param palletS     the same for a pallet or crate moved with a pallet jack or truck
 * @param walkMS      walking speed with freight, and back
 * @param stagingM    from the staging area to the trailer doors
 * @param liftS       extra for a unit set down above shoulder height
 * @param heavyKg     from this weight a unit is a two-person lift (or needs equipment)
 * @param loaders     people loading at the same time
 */
public record HandlingRates(double baseS, double palletS, double walkMS, double stagingM, double liftS,
                            double liftAboveCm, double heavyKg, double heavyFactor, int loaders) {

    public HandlingRates() {
        this(35.0, 75.0, 1.0, 8.0, 12.0, 150.0, 25.0, 1.6, 1);
    }

    public HandlingRates withBaseS(double v) {
        return new HandlingRates(v, palletS, walkMS, stagingM, liftS, liftAboveCm, heavyKg, heavyFactor, loaders);
    }

    public HandlingRates withPalletS(double v) {
        return new HandlingRates(baseS, v, walkMS, stagingM, liftS, liftAboveCm, heavyKg, heavyFactor, loaders);
    }

    public HandlingRates withWalkMS(double v) {
        return new HandlingRates(baseS, palletS, v, stagingM, liftS, liftAboveCm, heavyKg, heavyFactor, loaders);
    }

    public HandlingRates withStagingM(double v) {
        return new HandlingRates(baseS, palletS, walkMS, v, liftS, liftAboveCm, heavyKg, heavyFactor, loaders);
    }

    public HandlingRates withLiftS(double v) {
        return new HandlingRates(baseS, palletS, walkMS, stagingM, v, liftAboveCm, heavyKg, heavyFactor, loaders);
    }

    public HandlingRates withLiftAboveCm(double v) {
        return new HandlingRates(baseS, palletS, walkMS, stagingM, liftS, v, heavyKg, heavyFactor, loaders);
    }

    public HandlingRates withHeavyKg(double v) {
        return new HandlingRates(baseS, palletS, walkMS, stagingM, liftS, liftAboveCm, v, heavyFactor, loaders);
    }

    public HandlingRates withHeavyFactor(double v) {
        return new HandlingRates(baseS, palletS, walkMS, stagingM, liftS, liftAboveCm, heavyKg, v, loaders);
    }

    public HandlingRates withLoaders(int v) {
        return new HandlingRates(baseS, palletS, walkMS, stagingM, liftS, liftAboveCm, heavyKg, heavyFactor, v);
    }
}
