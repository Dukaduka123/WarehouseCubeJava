import Foundation

/**
 * WarehouseCube packing engine: everything it offers, in one place.
 *
 * The engine has no third-party dependencies, so it can be used on its own:
 *
 *   let run = try Engine.optimize(Truck(1360, 245, 270),
 *           JList<ItemType>.of(ItemType("BOX", "Carton", 60, 40, 40, 0.0, 50)), nil)
 *   for step in run.best.placements {
 *       ...
 *   }
 *
 * Units inside the engine are centimetres and kilograms.
 */
public enum Engine {

    public static let ENGINE_VERSION = Optimizer.ENGINE_VERSION

    public static let EPS: Double = Models.EPS
    public static let FREIGHT_TYPES: JList<String> = Models.FREIGHT_TYPES
    public static let MODE_LABELS: JMap<String, String> = Models.MODE_LABELS
    public static let MODES: JList<String> = Models.MODES
    public static let ROTATIONS: JList<String> = Models.ROTATIONS
    public static let AXES: JList<String> = Models.AXES
    public static let PLACEMENTS: JList<String> = Models.PLACEMENTS
    public static let OBSTACLE_KINDS: JList<String> = Models.OBSTACLE_KINDS
    // PORT: the three below take their type from the port of Packer (a map of names to
    // `Packer.Ordering`, a list of names, a float), so that this file does not fix it.
    public static let STRATEGIES = Packer.STRATEGIES
    public static let LEGACY_STRATEGIES = Packer.LEGACY_STRATEGIES
    public static let MIN_SUPPORT = Packer.MIN_SUPPORT

    public static func optimize(_ truck: Truck, _ items: JList<ItemType>, _ options: PackOptions?) throws -> Optimization {
        return try Optimizer.optimize(truck, items, options)
    }

    public static func pack(_ truck: Truck, _ items: JList<ItemType>, _ strategies: JList<String>?,
                            _ options: PackOptions?) throws -> PackResult {
        return try Optimizer.pack(truck, items, strategies, options)
    }

    public static func assess(_ truck: Truck, _ placements: JList<Placement>, _ options: PackOptions?,
                              _ unplaced: JList<Unplaced>?, _ strategy: String) throws -> PackResult {
        return try Optimizer.assess(truck, placements, options, unplaced, strategy)
    }

    public static func compare(_ truck: Truck, _ items: JList<ItemType>, _ options: PackOptions?,
                               _ modes: JList<String>) throws -> Optimization {
        return try Optimizer.compare(truck, items, options, modes)
    }

    public static func extend(_ truck: Truck, _ standing: JList<Placement>, _ items: JList<ItemType>,
                              _ options: PackOptions?) throws -> Optimization {
        return try Optimizer.extend(truck, standing, items, options)
    }

    public static func freeSpace(_ truck: Truck, _ placements: JList<Placement>) throws -> PyDict {
        return try Optimizer.freeSpace(truck, placements)
    }

    public static func planPass(_ truck: Truck, _ items: JList<ItemType>, _ opts: PackOptions, _ variant: Variant,
                                _ slab: Double?, _ deadline: Double?, _ standing: JList<Placement>?) throws -> PackResult {
        return try Optimizer.planPass(truck, items, opts, variant, slab, deadline, standing)
    }

    public static func buildVariants(_ opts: PackOptions, _ items: JList<ItemType>) throws -> JList<Variant> {
        return try Optimizer.buildVariants(opts, items)
    }

    public static func runVariant(_ truck: Truck, _ items: JList<ItemType>, _ opts: PackOptions, _ variant: Variant,
                                  _ slab: Double?, _ deadline: Double?, _ standing: JList<Placement>?) throws -> PackResult {
        return try Packer.runVariant(truck, items, opts, variant, slab, deadline, standing)
    }

    public static func evaluate(_ truck: Truck, _ placements: JList<Placement>, _ opts: PackOptions,
                                _ items: JList<ItemType>?) throws -> PyDict {
        return try Verify.evaluate(truck, placements, opts, items)
    }

    public static func sequence(_ placements: JList<Placement>) throws -> JList<Placement> {
        return try Verify.sequence(placements)
    }

    public static func unloadBlocked(_ placements: JList<Placement>) throws -> JList<Int> {
        return try Verify.unloadBlocked(placements)
    }

    public static func weightReport(_ truck: Truck, _ placements: JList<Placement>, _ opts: PackOptions) throws -> PyDict {
        return try Analysis.weightReport(truck, placements, opts)
    }

    public static func stabilityReport(_ truck: Truck, _ placements: JList<Placement>, _ opts: PackOptions) throws -> PyDict {
        return try Analysis.stabilityReport(truck, placements, opts)
    }

    public static func unloadingReport(_ placements: JList<Placement>, _ opts: PackOptions) throws -> PyDict {
        return try Analysis.unloadingReport(placements, opts)
    }

    public static func describe(_ p: Placement, _ truck: Truck, _ placements: JList<Placement>?, _ unit: String) throws -> String {
        return try Instructions.describe(p, truck, placements, unit)
    }

    public static func handlingNotes(_ p: Placement) throws -> JList<String> {
        return try Instructions.handlingNotes(p)
    }

    public static func readItemsCsv(_ path: String) throws -> JList<ItemType> {
        return try CsvIo.readItemsCsv(path)
    }

    public static func readItemsText(_ text: String) throws -> JList<ItemType> {
        return try CsvIo.readItemsText(text)
    }

    public static func writePlanCsv(_ result: PackResult, _ path: String) throws {
        try CsvIo.writePlanCsv(result, path)
    }
}
