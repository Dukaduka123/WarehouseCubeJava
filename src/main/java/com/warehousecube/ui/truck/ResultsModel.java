package com.warehousecube.ui.truck;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Units;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What the results panel says about a plan, apart from how it is drawn: which of the weight
 * blocks applies, the words of every figure, the rows of the freight that was left behind.
 */
public final class ResultsModel {
    private ResultsModel() {
    }

    private static boolean text(Object v) {
        return v instanceof String s && !s.isEmpty();
    }

    private static String number(Object v) {
        return v instanceof Number n ? Js.str(n.doubleValue()) : String.valueOf(v);
    }

    public static String title(Map<String, Object> plan) {
        return "Results" + (plan != null ? " · Truck " + number(plan.get("load_number")) : "");
    }

    public static String emptyText(boolean running) {
        return running ? "The optimization is running…" : "Add a truck, import the freight and click Optimize Load. The result appears here.";
    }

    // ------------------------------------------------------------------ summary

    public static String cubeLabel(Map<String, Object> plan) {
        return "Cube utilization" + (Docs.bool(plan, "edited") ? " · adjusted by hand" : "");
    }

    /** Every loaded unit has a known weight and the plan was checked with weights. */
    public static boolean weightsKnown(Map<String, Object> summary) {
        return "known".equals(summary.get("weight_status")) && !Docs.bool(summary, "geometry_only");
    }

    /** Which block stands under the cube utilization. */
    public enum WeightBlock {
        /** The payload is limited and every weight is known: the weight utilization. */
        UTILIZATION,
        /** Weights are missing: the plan was checked for geometry only. */
        GEOMETRY_ONLY,
        /** Weights are known but the truck has no payload limit. */
        NO_LIMIT
    }

    public static WeightBlock weightBlock(Map<String, Object> summary) {
        if (summary.get("payload_utilization") != null && weightsKnown(summary)) {
            return WeightBlock.UTILIZATION;
        }
        if (Docs.bool(summary, "geometry_only") || !"known".equals(summary.get("weight_status"))) {
            return WeightBlock.GEOMETRY_ONLY;
        }
        return WeightBlock.NO_LIMIT;
    }

    public static final String GEOMETRY_TITLE = "Geometry-only plan — weights not verified";

    public static String geometryText(Map<String, Object> summary) {
        double unknown = Docs.num(summary, "unknown_weight_units", Double.NaN);
        String who = "unknown".equals(summary.get("weight_status")) ? "No loaded unit has a known weight"
                : Format.plural(unknown, "loaded unit") + " " + (unknown == 1 ? "has" : "have") + " no known weight";
        return who + ", so payload, stacking weight and weight distribution were not checked.";
    }

    public static String payloadLine(Map<String, Object> summary, String weightUnit) {
        return Units.formatWeight(Docs.num(summary, "loaded_weight_kg"), weightUnit) + " of " + Units.formatWeight(Docs.num(summary, "max_payload_kg"), weightUnit) + " payload";
    }

    public static String loadedWeightText(Map<String, Object> summary, String weightUnit) {
        Double kg = Docs.num(summary, "loaded_weight_kg");
        return kg == null ? "unknown" : Units.formatWeight(kg, weightUnit);
    }

    /** Only the units with a known weight are in the loaded weight. */
    public static boolean knownPartOnly(Map<String, Object> summary) {
        return "partial".equals(summary.get("weight_status")) && summary.get("loaded_weight_kg") != null;
    }

    public static String remainingPayloadText(Map<String, Object> summary, String weightUnit) {
        Double left = Docs.num(summary, "remaining_payload_kg");
        if (left != null) {
            return Units.formatWeight(left, weightUnit);
        }
        return summary.get("max_payload_kg") == null ? "no limit set" : "not verified";
    }

    /** A share in whole percent, as the split bars write it. */
    public static String share(double pct) {
        return Js.toFixed(pct, 0) + "%";
    }

    /** The width of the first part of a split bar, from 0 to 1. */
    public static double shareWidth(double pct) {
        return Math.max(0, Math.min(100, pct)) / 100;
    }

    public static String splitLabel(String label, String aLabel, double a, String bLabel, double b) {
        return label + ": " + aLabel + " " + Js.toFixed(a, 0) + " percent, " + bLabel + " " + Js.toFixed(b, 0) + " percent";
    }

    /** An estimated weight on a support, with its limit when one is set. */
    public static String axleText(Double kg, Double limitKg, String weightUnit) {
        return Units.formatWeight(kg, weightUnit) + (limitKg != null ? " of " + Units.formatWeight(limitKg, weightUnit) : "");
    }

    public static String strategyText(Map<String, Object> summary) {
        String strategy = Docs.str(summary, "strategy");
        return strategy == null || strategy.isEmpty() ? "–" : strategy;
    }

    public static String strategiesTried(Map<String, Object> summary) {
        return Format.count(Docs.num(summary, "variants_run")) + " of " + Format.count(Docs.num(summary, "variants_total"));
    }

    // ------------------------------------------------------------------ validation

    /** "pass", "fail" or "na" (the check does not apply to this plan). */
    public static String checkState(Map<String, Object> check) {
        return !Docs.bool(check, "applies") ? "na" : Docs.bool(check, "ok") ? "pass" : "fail";
    }

    public static String checkWord(Map<String, Object> check) {
        String state = checkState(check);
        if ("pass".equals(state)) {
            return "Pass";
        }
        if ("fail".equals(state)) {
            Double problems = Docs.num(check, "problems");
            return "Fail" + (problems != null && problems != 0 && !problems.isNaN() ? " (" + Format.count(problems) + ")" : "");
        }
        return "Not applicable";
    }

    public static String violationsTitle(List<Map<String, Object>> violations) {
        return Format.plural(violations.size(), "violation");
    }

    /** The first hundred violations as lines, then how many more there are. */
    public static List<String> violationLines(List<Map<String, Object>> violations) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < violations.size() && i < 100; i++) {
            Map<String, Object> x = violations.get(i);
            out.add((x.get("step") != null ? "Step " + number(x.get("step")) + ": " : "") + Docs.str(x, "message", ""));
        }
        if (violations.size() > 100) {
            out.add("and " + Format.count(violations.size() - 100) + " more");
        }
        return out;
    }

    // ------------------------------------------------------------------ warnings

    /** "danger", "warning" or "info": anything unknown reads as a note. */
    public static String severity(Map<String, Object> warning) {
        String s = Docs.str(warning, "severity", "");
        return "danger".equals(s) || "warning".equals(s) ? s : "info";
    }

    public static String severityWord(String severity) {
        return switch (severity) {
            case "danger" -> "Problem";
            case "warning" -> "Warning";
            default -> "Note";
        };
    }

    public static String severityClass(String severity) {
        return switch (severity) {
            case "danger" -> "text-danger-fg";
            case "warning" -> "text-warning-fg";
            default -> "text-muted-foreground";
        };
    }

    /** "Warning · step 12: " */
    public static String warningLead(Map<String, Object> warning) {
        return severityWord(severity(warning)) + (warning.get("step") != null ? " · step " + number(warning.get("step")) : "") + ": ";
    }

    // ------------------------------------------------------------------ freight not loaded

    /** One row of the table of freight that was left behind. */
    public record UnplacedRow(String key, String sku, String description, double count, String dims, String weight, String reason) {
    }

    private static String firstText(Object... values) {
        for (Object v : values) {
            if (text(v)) {
                return (String) v;
            }
        }
        return "";
    }

    private static UnplacedRow row(String key, Map<String, Object> line, String missing, double count, String reason, String lengthUnit, String weightUnit) {
        String description = line == null ? missing : firstText(line.get("name"), line.get("description"));
        String dims = line == null ? "–" : Units.formatDims(Docs.num(line, "length_cm"), Docs.num(line, "width_cm"), Docs.num(line, "height_cm"), lengthUnit);
        String weight = line == null ? "–" : line.get("weight_kg") == null ? "unknown" : Units.formatWeight(Docs.num(line, "weight_kg"), weightUnit);
        return new UnplacedRow(key, line == null ? "" : Docs.str(line, "sku", ""), description, count, dims, weight, reason);
    }

    /**
     * What was left behind. One plan: what this plan could not take, described by the plan's
     * own copy of the freight. Several plans: what is left after the last truck, described by
     * the freight list as it is now.
     */
    public static List<UnplacedRow> unplacedRows(Map<String, Object> plan, List<Map<String, Object>> lines, List<Map<String, Object>> remaining,
            boolean several, String lengthUnit, String weightUnit) {
        List<UnplacedRow> rows = new ArrayList<>();
        if (several) {
            int i = 0;
            for (Map<String, Object> r : remaining) {
                Map<String, Object> l = Docs.byKey(lines, "id", r.get("line_id"));
                rows.add(row(Docs.str(r, "line_id") + "|" + i, l, "Freight no longer in the list", Docs.num(r, "count", Double.NaN), Docs.str(r, "reason_text"),
                        lengthUnit, weightUnit));
                i++;
            }
        } else {
            List<Map<String, Object>> planLines = Docs.maps(plan, "lines");
            int i = 0;
            for (Map<String, Object> u : Docs.maps(plan, "unplaced")) {
                Double index = Docs.num(u, "line");
                Map<String, Object> l = index != null && index >= 0 && index < planLines.size() && index == Math.rint(index) ? planLines.get(index.intValue()) : null;
                rows.add(row(number(u.get("line")) + "|" + i, l, "", Docs.num(u, "count", Double.NaN), Docs.str(u, "reason_text"), lengthUnit, weightUnit));
                i++;
            }
        }
        return rows;
    }

    public static double unplacedTotal(List<UnplacedRow> rows) {
        double n = 0;
        for (UnplacedRow r : rows) {
            n += r.count();
        }
        return n;
    }

    public static String unplacedTitle(boolean several) {
        return several ? "Freight not loaded on any truck" : "Freight not loaded";
    }

    public static String skuText(UnplacedRow row) {
        return row.sku().isEmpty() ? "–" : row.sku();
    }

    // ------------------------------------------------------------------ all trucks

    /** The units that are on no truck after the last one. */
    public static double leftBehind(List<Map<String, Object>> remaining) {
        double n = 0;
        for (Map<String, Object> r : remaining) {
            n += Docs.num(r, "count", Double.NaN);
        }
        return n;
    }

    public static final String FLEET_NOTE =
            "Trailer loads are not fleet size: one truck can make several of these trips. This counts the loads needed, not how many vehicles to send.";

    public static String adjustLabel(String mode) {
        return "adjust".equals(mode) ? "Finish adjusting" : "Adjust manually";
    }

    /** The mode the Adjust button switches to. */
    public static String adjustTarget(String mode) {
        return "adjust".equals(mode) ? "view" : "adjust";
    }
}
