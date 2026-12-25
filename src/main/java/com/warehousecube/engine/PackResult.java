package com.warehousecube.engine;

import com.warehousecube.util.Py;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One loading plan: what stands where, in loading order, and what was left behind. */
public final class PackResult {

    /** A freight line and how many of its units were left behind. */
    public record Left(ItemType item, int count) {
    }

    public Truck truck;
    public List<Placement> placements = new ArrayList<>();
    /** (item, count left behind) */
    public List<Left> unplaced = new ArrayList<>();
    public String strategy = "";
    public List<Unplaced> unplacedDetail = new ArrayList<>();
    public String mode = "";
    /** e.g. "Best volume", "Shortest load" */
    public List<String> labels = new ArrayList<>();
    public Map<String, Object> metrics = new LinkedHashMap<>();
    /** Weight, stability, unloading reports. */
    public Map<String, Object> analysis = new LinkedHashMap<>();
    /** Result of the independent checker. */
    public Map<String, Object> validation = new LinkedHashMap<>();
    public int totalUnits;
    public double totalVolume;

    public PackResult(Truck truck) {
        this.truck = truck;
    }

    public PackResult(Truck truck, List<Placement> placements) {
        this.truck = truck;
        this.placements = placements;
    }

    public PackResult(Truck truck, List<Placement> placements, String strategy, String mode) {
        this.truck = truck;
        this.placements = placements;
        this.strategy = strategy;
        this.mode = mode;
    }

    /** Every field, in declaration order. */
    public PackResult(Truck truck, List<Placement> placements, List<Left> unplaced, String strategy,
                      List<Unplaced> unplacedDetail, String mode, List<String> labels, Map<String, Object> metrics,
                      Map<String, Object> analysis, Map<String, Object> validation, int totalUnits,
                      double totalVolume) {
        this.truck = truck;
        this.placements = placements;
        this.unplaced = unplaced;
        this.strategy = strategy;
        this.unplacedDetail = unplacedDetail;
        this.mode = mode;
        this.labels = labels;
        this.metrics = metrics;
        this.analysis = analysis;
        this.validation = validation;
        this.totalUnits = totalUnits;
        this.totalVolume = totalVolume;
    }

    public double usedVolume() {
        Models.Sum total = new Models.Sum();
        for (Placement p : placements) {
            total.add(p.l * p.w * p.h);
        }
        return total.value();
    }

    public double usedWeight() {
        Models.Sum total = new Models.Sum();
        for (Placement p : placements) {
            total.add(p.item.weight);
        }
        return total.value();
    }

    public double volumeUtilization() {
        double usable = truck.usableVolume();
        return usable != 0.0 ? usedVolume() / usable : 0.0;
    }

    /** How far from the front wall the load reaches (cm of trailer length used). */
    public double loadLength() {
        if (placements.isEmpty()) {
            return 0.0;
        }
        double best = placements.get(0).x2();
        for (Placement p : placements) {
            double v = p.x2();
            if (v > best) {
                best = v;
            }
        }
        return best;
    }

    /**
     * Identifies the arrangement (not the order), to spot duplicate plans: one row per placement
     * (line, x, y, z, l, w, h rounded to 3 decimals), sorted. Two plans with equal signatures have
     * the same freight in the same places.
     */
    public List<List<Double>> signature() {
        List<List<Double>> rows = new ArrayList<>(placements.size());
        for (Placement p : placements) {
            rows.add(List.of((double) p.line, Py.round(p.x, 3) + 0.0, Py.round(p.y, 3) + 0.0, Py.round(p.z, 3) + 0.0,
                    Py.round(p.l, 3) + 0.0, Py.round(p.w, 3) + 0.0, Py.round(p.h, 3) + 0.0));
        }
        rows.sort((a, b) -> {
            for (int k = 0; k < 7; k++) {
                int c = Models.cmp(a.get(k), b.get(k));
                if (c != 0) {
                    return c;
                }
            }
            return 0;
        });
        return List.copyOf(rows);
    }

    /** A copy that shares the lists and reports of this one. */
    public PackResult copy() {
        return new PackResult(truck, placements, unplaced, strategy, unplacedDetail, mode, labels, metrics, analysis,
                validation, totalUnits, totalVolume);
    }

    public PackResult withTruck(Truck v) {
        PackResult r = copy();
        r.truck = v;
        return r;
    }

    public PackResult withPlacements(List<Placement> v) {
        PackResult r = copy();
        r.placements = v;
        return r;
    }

    public PackResult withUnplaced(List<Left> v) {
        PackResult r = copy();
        r.unplaced = v;
        return r;
    }

    public PackResult withStrategy(String v) {
        PackResult r = copy();
        r.strategy = v;
        return r;
    }

    public PackResult withUnplacedDetail(List<Unplaced> v) {
        PackResult r = copy();
        r.unplacedDetail = v;
        return r;
    }

    public PackResult withMode(String v) {
        PackResult r = copy();
        r.mode = v;
        return r;
    }

    public PackResult withLabels(List<String> v) {
        PackResult r = copy();
        r.labels = v;
        return r;
    }

    public PackResult withMetrics(Map<String, Object> v) {
        PackResult r = copy();
        r.metrics = v;
        return r;
    }

    public PackResult withAnalysis(Map<String, Object> v) {
        PackResult r = copy();
        r.analysis = v;
        return r;
    }

    public PackResult withValidation(Map<String, Object> v) {
        PackResult r = copy();
        r.validation = v;
        return r;
    }

    public PackResult withTotalUnits(int v) {
        PackResult r = copy();
        r.totalUnits = v;
        return r;
    }

    public PackResult withTotalVolume(double v) {
        PackResult r = copy();
        r.totalVolume = v;
        return r;
    }
}
