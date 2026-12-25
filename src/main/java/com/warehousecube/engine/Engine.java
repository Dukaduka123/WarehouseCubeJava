package com.warehousecube.engine;

import java.util.List;
import java.util.Map;

/**
 * WarehouseCube packing engine: everything it offers, in one place.
 *
 * <p>The engine has no third-party dependencies, so it can be used on its own:
 * <pre>
 *   Optimization run = Engine.optimize(new Truck(1360, 245, 270),
 *           List.of(new ItemType("BOX", "Carton", 60, 40, 40, 0.0, 50)), null);
 *   for (Placement step : run.best.placements) {
 *       ...
 *   }
 * </pre>
 *
 * <p>Units inside the engine are centimetres and kilograms.
 */
public final class Engine {
    private Engine() {
    }

    public static final String ENGINE_VERSION = Optimizer.ENGINE_VERSION;

    public static final double EPS = Models.EPS;
    public static final List<String> FREIGHT_TYPES = Models.FREIGHT_TYPES;
    public static final Map<String, String> MODE_LABELS = Models.MODE_LABELS;
    public static final List<String> MODES = Models.MODES;
    public static final List<String> ROTATIONS = Models.ROTATIONS;
    public static final List<String> AXES = Models.AXES;
    public static final List<String> PLACEMENTS = Models.PLACEMENTS;
    public static final List<String> OBSTACLE_KINDS = Models.OBSTACLE_KINDS;
    public static final Map<String, Packer.Ordering> STRATEGIES = Packer.STRATEGIES;
    public static final List<String> LEGACY_STRATEGIES = Packer.LEGACY_STRATEGIES;
    public static final double MIN_SUPPORT = Packer.MIN_SUPPORT;

    public static Optimization optimize(Truck truck, List<ItemType> items, PackOptions options) {
        return Optimizer.optimize(truck, items, options);
    }

    public static PackResult pack(Truck truck, List<ItemType> items, List<String> strategies, PackOptions options) {
        return Optimizer.pack(truck, items, strategies, options);
    }

    public static PackResult assess(Truck truck, List<Placement> placements, PackOptions options,
                                    List<Unplaced> unplaced, String strategy) {
        return Optimizer.assess(truck, placements, options, unplaced, strategy);
    }

    public static Optimization compare(Truck truck, List<ItemType> items, PackOptions options, List<String> modes) {
        return Optimizer.compare(truck, items, options, modes);
    }

    public static Optimization extend(Truck truck, List<Placement> standing, List<ItemType> items,
                                      PackOptions options) {
        return Optimizer.extend(truck, standing, items, options);
    }

    public static Map<String, Object> freeSpace(Truck truck, List<Placement> placements) {
        return Optimizer.freeSpace(truck, placements);
    }

    public static PackResult planPass(Truck truck, List<ItemType> items, PackOptions opts, Variant variant,
                                      Double slab, Double deadline, List<Placement> standing) {
        return Optimizer.planPass(truck, items, opts, variant, slab, deadline, standing);
    }

    public static List<Variant> buildVariants(PackOptions opts, List<ItemType> items) {
        return Optimizer.buildVariants(opts, items);
    }

    public static PackResult runVariant(Truck truck, List<ItemType> items, PackOptions opts, Variant variant,
                                        Double slab, Double deadline, List<Placement> standing) {
        return Packer.runVariant(truck, items, opts, variant, slab, deadline, standing);
    }

    public static Map<String, Object> evaluate(Truck truck, List<Placement> placements, PackOptions opts,
                                               List<ItemType> items) {
        return Verify.evaluate(truck, placements, opts, items);
    }

    public static List<Placement> sequence(List<Placement> placements) {
        return Verify.sequence(placements);
    }

    public static List<Integer> unloadBlocked(List<Placement> placements) {
        return Verify.unloadBlocked(placements);
    }

    public static Map<String, Object> weightReport(Truck truck, List<Placement> placements, PackOptions opts) {
        return Analysis.weightReport(truck, placements, opts);
    }

    public static Map<String, Object> stabilityReport(Truck truck, List<Placement> placements, PackOptions opts) {
        return Analysis.stabilityReport(truck, placements, opts);
    }

    public static Map<String, Object> unloadingReport(List<Placement> placements, PackOptions opts) {
        return Analysis.unloadingReport(placements, opts);
    }

    public static String describe(Placement p, Truck truck, List<Placement> placements, String unit) {
        return Instructions.describe(p, truck, placements, unit);
    }

    public static List<String> handlingNotes(Placement p) {
        return Instructions.handlingNotes(p);
    }

    public static List<ItemType> readItemsCsv(String path) {
        return CsvIo.readItemsCsv(path);
    }

    public static List<ItemType> readItemsText(String text) {
        return CsvIo.readItemsText(text);
    }

    public static void writePlanCsv(PackResult result, String path) {
        CsvIo.writePlanCsv(result, path);
    }
}
