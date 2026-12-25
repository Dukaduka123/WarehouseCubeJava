package com.warehousecube.ui.truck;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.lib.Structures;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * What the left panel of the Truck section and the truck dialogs say and decide, apart from
 * how it is drawn: the texts, which step is done, the patches a control makes to the
 * settings, the checks of the truck form.
 */
public final class TruckModel {
    private TruckModel() {
    }

    /** The warning that goes with a truck made from a preset until its dimensions are confirmed. */
    public static final String UNVERIFIED_TEXT = "Typical preset dimensions — verify against your equipment";

    private static boolean text(Object v) {
        return v instanceof String s && !s.isEmpty();
    }

    private static Map<String, Object> settings(AppState s) {
        return Docs.map(s.project(), "settings");
    }

    // ------------------------------------------------------------------ step 1: truck

    /** Step 1 is done when there is a truck and the selected one has no problem. */
    public static boolean truckStepDone(AppState s) {
        return !Docs.list(s.project(), "trucks").isEmpty() && s.truckProblems().isEmpty();
    }

    public static boolean multi(AppState s) {
        return "multi".equals(Docs.str(settings(s), "planning"));
    }

    /** What clicking a truck in the list does, in words. */
    public static String rowTitle(boolean multi) {
        return multi ? "Show this truck" : "Use this truck";
    }

    /** The notice under a truck whose dimensions nobody confirmed. */
    public static String unverifiedNotice(Map<String, Object> truck) {
        return text(truck.get("preset")) ? UNVERIFIED_TEXT : "Dimensions not verified — measure your equipment and confirm";
    }

    public static String dimsText(Map<String, Object> truck, String lengthUnit) {
        return Units.formatDims(Docs.num(truck, "length_cm"), Docs.num(truck, "width_cm"), Docs.num(truck, "height_cm"), lengthUnit);
    }

    public static String payloadText(Map<String, Object> truck, String weightUnit) {
        Double payload = Docs.num(truck, "max_payload_kg");
        return payload != null ? Units.formatWeight(payload, weightUnit) : "not limited";
    }

    /** The door opening; the inside size where no door size is set. */
    public static String doorText(Map<String, Object> truck, String lengthUnit) {
        Double w = Docs.num(truck, "door_width_cm");
        Double h = Docs.num(truck, "door_height_cm");
        return Units.formatLength(w != null ? w : Docs.num(truck, "width_cm"), lengthUnit, false, null) + " × "
                + Units.formatLength(h != null ? h : Docs.num(truck, "height_cm"), lengthUnit);
    }

    /** "2 structures", or null when nothing is built into the truck. */
    public static String builtInText(Map<String, Object> truck) {
        int n = Docs.list(truck, "structures").size();
        return n > 0 ? Format.plural(n, "structure") : null;
    }

    /**
     * The name a truck gets when the rename field is committed, or null when nothing changes:
     * an empty name, the same name, and a name another truck has are ignored.
     */
    public static String renameTo(String typed, Map<String, Object> truck, List<Map<String, Object>> trucks) {
        String name = Js.trim(typed == null ? "" : typed);
        if (name.isEmpty() || name.equals(Docs.str(truck, "name"))) {
            return null;
        }
        for (Map<String, Object> t : trucks) {
            if (!Docs.same(t.get("id"), truck.get("id")) && name.equals(Docs.str(t, "name"))) {
                return null;
            }
        }
        return name;
    }

    // ------------------------------------------------------------------ step 2: freight

    private static Set<Object> lineIds(List<Map<String, Object>> problems, boolean errorsOnly) {
        Set<Object> ids = new HashSet<>();
        for (Map<String, Object> p : problems) {
            if (!errorsOnly || "error".equals(p.get("severity"))) {
                Object id = p.get("line_id");
                ids.add(id instanceof Number n ? (Object) n.doubleValue() : id);
            }
        }
        return ids;
    }

    /** How many freight records have something to look at. */
    public static int attention(List<Map<String, Object>> problems) {
        return lineIds(problems, false).size();
    }

    /** How many freight records have an error and cannot be planned. */
    public static int errors(List<Map<String, Object>> problems) {
        return lineIds(problems, true).size();
    }

    /** Step 2 is done when there is freight and no record has an error. */
    public static boolean freightStepDone(AppState s) {
        return !Docs.list(s.project(), "lines").isEmpty() && errors(s.lineProblems()) == 0;
    }

    public static String attentionText(int attention) {
        return Format.plural(attention, "record") + " need" + (attention == 1 ? "s" : "") + " attention";
    }

    public static String errorsText(int errors) {
        return Format.plural(errors, "record") + " with an error cannot be planned.";
    }

    public static String importLabel(boolean hasLines) {
        return hasLines ? "Import another Excel file" : "Import Excel";
    }

    public static String viewFreightLabel(boolean hasLines) {
        return hasLines ? "View / edit freight" : "Enter freight by hand";
    }

    /** The file the freight came from, with its sheet; null when it is not known. */
    public static String importInfoText(Map<String, Object> info) {
        if (info == null || !text(info.get("filename"))) {
            return null;
        }
        return Docs.str(info, "filename") + (text(info.get("sheet")) ? " · " + Docs.str(info, "sheet") : "");
    }

    public static String knownWeightText(Project.FreightTotals totals, String weightUnit) {
        return totals.missingWeightRecords() == totals.records() ? "unknown" : Units.formatWeight(totals.knownWeightKg(), weightUnit);
    }

    // ------------------------------------------------------------------ step 3: optimize

    /** Step 3 is done when plans exist and are those of the current trucks, freight and settings. */
    public static boolean optimizeStepDone(AppState s) {
        return !Docs.list(s.project(), "plans").isEmpty() && !s.outdated();
    }

    /** The search mode the settings name, as the backend describes it, or null. */
    public static Map<String, Object> mode(AppState s) {
        return Docs.byKey(Docs.maps(s.boot(), "modes"), "key", settings(s).get("mode"));
    }

    public static String targetText(Map<String, Object> mode) {
        return "target " + number(mode.get("time_limit_s")) + " s";
    }

    /** The words of the empty time limit field: the limit of the chosen mode. */
    public static String timeLimitPlaceholder(Map<String, Object> mode) {
        return mode != null ? number(mode.get("time_limit_s")) + " (" + Docs.str(mode, "label") + ")" : "mode default";
    }

    private static String number(Object v) {
        return v instanceof Number n ? Js.str(n.doubleValue()) : String.valueOf(v);
    }

    public static String minSupportLabel(Map<String, Object> settings) {
        return "Minimum support under each unit: " + Format.percent(Docs.num(settings, "min_support"));
    }

    /** The position of the support slider: whole percent. */
    public static double minSupportPercent(Map<String, Object> settings) {
        return Js.round(Docs.num(settings, "min_support", Double.NaN) * 100);
    }

    /** The truck type added automatically stays the chosen one, else becomes the first truck. */
    private static Object autoTruck(Map<String, Object> settings, List<Map<String, Object>> trucks) {
        Object chosen = settings.get("auto_truck_id");
        return chosen != null ? chosen : trucks.isEmpty() ? null : trucks.get(0).get("id");
    }

    /** What choosing "Several trucks" changes in the settings. */
    public static Map<String, Object> planningMultiPatch(Map<String, Object> settings, List<Map<String, Object>> trucks) {
        return Docs.of("planning", "multi", "auto_truck_id", autoTruck(settings, trucks));
    }

    /** What the switch for adding trucks automatically changes in the settings. */
    public static Map<String, Object> autoAllocatePatch(boolean on, Map<String, Object> settings, List<Map<String, Object>> trucks) {
        return Docs.of("auto_allocate", on, "auto_truck_id", autoTruck(settings, trucks));
    }

    /** Is the truck type to add one of the trucks of the project? */
    public static boolean autoTruckKnown(Map<String, Object> settings, List<Map<String, Object>> trucks) {
        Object id = settings.get("auto_truck_id");
        for (Map<String, Object> t : trucks) {
            if (Docs.same(t.get("id"), id)) {
                return true;
            }
        }
        return false;
    }

    /** The categories the freight uses, each once, sorted. */
    public static List<String> categories(List<Map<String, Object>> lines) {
        TreeSet<String> seen = new TreeSet<>();
        for (Map<String, Object> l : lines) {
            String c = Js.trim(Docs.str(l, "category", ""));
            if (!c.isEmpty()) {
                seen.add(c);
            }
        }
        return new ArrayList<>(seen);
    }

    /** One choice of a category select: the stored value and the words shown. */
    public record Choice(String value, String label) {
    }

    /** "Any category", a stored category the freight no longer has, then the categories of the freight. */
    public static List<Choice> categoryChoices(String value, List<String> categories) {
        List<Choice> out = new ArrayList<>();
        out.add(new Choice("*", "Any category"));
        if (value != null && !value.isEmpty() && !"*".equals(value) && !categories.contains(value)) {
            out.add(new Choice(value, value));
        }
        for (String c : categories) {
            out.add(new Choice(c, c));
        }
        return out;
    }

    /** A new rule: the second category must not stand on the first. */
    public static Map<String, Object> newRule(List<String> categories) {
        return Docs.of("lower", categories.size() > 0 ? categories.get(0) : "*", "upper", categories.size() > 1 ? categories.get(1) : "*", "allowed", false);
    }

    public static List<Map<String, Object>> withRule(List<Map<String, Object>> rules, int index, String key, Object value) {
        List<Map<String, Object>> out = new ArrayList<>(rules.size());
        for (int k = 0; k < rules.size(); k++) {
            out.add(k == index ? Docs.with(rules.get(k), key, value) : rules.get(k));
        }
        return out;
    }

    public static List<Map<String, Object>> withoutRule(List<Map<String, Object>> rules, int index) {
        List<Map<String, Object>> out = new ArrayList<>(rules);
        if (index >= 0 && index < out.size()) {
            out.remove(index);
        }
        return out;
    }

    // ------------------------------------------------------------------ the optimize action

    /** The pallets of the project that have something on them. */
    public static long loadedPallets(AppState s) {
        long n = 0;
        for (Map<String, Object> p : Docs.maps(s.project(), "pallets")) {
            if (!Docs.list(p, "contents").isEmpty()) {
                n++;
            }
        }
        return n;
    }

    public static String palletHint(long pallets) {
        return Format.plural(pallets, "pallet") + " in this project. The plan uses them, approved consolidations and freight that is on no pallet.";
    }

    public static String jobTitle(boolean cancelling) {
        return cancelling ? "Stopping…" : "Optimizing…";
    }

    public static String jobStage(Map<String, Object> status) {
        String stage = Docs.str(status, "stage");
        return stage == null || stage.isEmpty() ? "Starting…" : stage;
    }

    public static String jobPercent(Map<String, Object> status) {
        Double progress = Docs.num(status, "progress");
        return Format.percent(progress == null ? 0.0 : progress);
    }

    /** The parts of "Best so far: 59.2% cube, 671 of 774 units (truck 2)": before, the figure, after. Null without a best plan. */
    public static String[] jobBest(Map<String, Object> status) {
        Map<String, Object> best = Docs.map(status, "best");
        if (best == null) {
            return null;
        }
        Double truck = Docs.num(best, "truck");
        return new String[] {
            "Best so far: ",
            Format.percent(Docs.num(best, "cube_utilization"), 1),
            " cube, " + Format.count(Docs.num(best, "loaded_units")) + " of " + Format.count(Docs.num(best, "total_units")) + " units"
                    + (truck != null && truck > 1 ? " (truck " + Js.str(truck) + ")" : "")};
    }

    // ------------------------------------------------------------------ add truck dialog

    public static String cardPayloadText(Map<String, Object> truck, String weightUnit) {
        Double payload = Docs.num(truck, "max_payload_kg");
        return payload != null ? "Payload " + Units.formatWeight(payload, weightUnit) : "Payload not set";
    }

    /** A preset's truck as a template: never verified, whatever the preset says. */
    public static Map<String, Object> presetTemplate(Map<String, Object> preset) {
        return Docs.with(Docs.map(preset, "truck"), "verified", false);
    }

    public static String savedNote(Map<String, Object> saved) {
        return Docs.bool(Docs.map(saved, "truck"), "verified") ? "Verified dimensions" : null;
    }

    // ------------------------------------------------------------------ structures

    /** What is known about a kind of structure, or null for a kind the interface does not know. */
    public static Structures.Kind kindInfo(String key) {
        for (Structures.Kind k : Structures.STRUCTURE_KINDS) {
            if (k.key().equals(key)) {
                return k;
            }
        }
        return null;
    }

    /** The kinds on offer: the backend's list, else the interface's own. */
    public static List<Choice> structureKinds(Map<String, Object> boot) {
        List<Choice> out = new ArrayList<>();
        Object given = boot == null ? null : boot.get("structure_kinds");
        if (given != null) {
            for (Map<String, Object> k : Docs.maps(given)) {
                out.add(new Choice(Docs.str(k, "key"), Docs.str(k, "label")));
            }
        } else {
            for (Structures.Kind k : Structures.STRUCTURE_KINDS) {
                out.add(new Choice(k.key(), k.label()));
            }
        }
        return out;
    }

    /** A new structure of a kind in the front left corner on the floor, without a size. */
    public static Map<String, Object> newStructure(String kind) {
        Structures.Kind k = kindInfo(kind);
        return Docs.of("name", "", "kind", kind, "x_cm", 0L, "y_cm", 0L, "z_cm", 0L, "length_cm", 0L, "width_cm", 0L, "height_cm", 0L,
                "bears_load", k != null && k.bears(), "max_load_kg", null, "is_floor", k != null && k.floor());
    }

    /** Changing the kind sets what that kind usually is; a kind that carries nothing has no load limit. */
    public static Map<String, Object> kindPatch(Map<String, Object> structure, String kind) {
        Structures.Kind k = kindInfo(kind);
        boolean bears = k != null && k.bears();
        return Docs.of("kind", kind, "bears_load", bears, "is_floor", k != null && k.floor(), "max_load_kg", bears ? structure.get("max_load_kg") : null);
    }

    /** What the switch "Freight may stand on it" changes: without it there is no load limit. */
    public static Map<String, Object> bearsPatch(Map<String, Object> structure, boolean on) {
        return Docs.of("bears_load", on, "max_load_kg", on ? structure.get("max_load_kg") : null);
    }

    public static List<Map<String, Object>> patchStructure(List<Map<String, Object>> list, int index, Map<String, Object> patch) {
        List<Map<String, Object>> out = new ArrayList<>(list.size());
        for (int k = 0; k < list.size(); k++) {
            out.add(k == index ? Docs.merge(list.get(k), patch) : list.get(k));
        }
        return out;
    }

    public static List<Map<String, Object>> removeStructure(List<Map<String, Object>> list, int index) {
        List<Map<String, Object>> out = new ArrayList<>(list);
        if (index >= 0 && index < out.size()) {
            out.remove(index);
        }
        return out;
    }

    /** What decides which controls the rows of the structures editor have: the kind of each and whether it carries freight. */
    public static String structuresShape(List<Map<String, Object>> list) {
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> s : list) {
            sb.append(Docs.str(s, "kind")).append(Docs.bool(s, "bears_load") ? "+" : "-").append('|');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ truck editor

    /** A size as a field shows it: nothing for a size that is not set (zero). */
    public static Double sizeOrNull(Map<String, Object> doc, String key) {
        Double v = Docs.num(doc, key);
        return v == null || v == 0 || v.isNaN() ? null : v;
    }

    /** The value a field of the truck reports, stored: zero where the truck needs a number. */
    public static Object orZero(Double v) {
        return v != null ? (Object) v : (Object) 0L;
    }

    public static String editorTitle(boolean isNew, Map<String, Object> original) {
        if (isNew) {
            return "Custom truck";
        }
        String name = Docs.str(original, "name");
        return "Edit " + (name != null ? name : "truck");
    }

    public static String editorDescription(String lengthUnit, String weightUnit) {
        return "Inside dimensions of the loading space, in " + lengthUnit + " and " + weightUnit + ".";
    }

    /** What is wrong with the name of the truck being edited, or null. */
    public static String nameProblem(Map<String, Object> draft, List<Map<String, Object>> trucks) {
        String name = Js.trim(Docs.str(draft, "name", ""));
        if (name.isEmpty()) {
            return "Give the truck a name";
        }
        for (Map<String, Object> t : trucks) {
            if (!Docs.same(t.get("id"), draft.get("id")) && name.equals(Docs.str(t, "name"))) {
                return "Another truck already has this name";
            }
        }
        return null;
    }

    /** The first message for each field among the problems the backend found. */
    public static Map<String, String> fieldErrors(List<Map<String, Object>> problems) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map<String, Object> p : problems) {
            if (text(p.get("field")) && !out.containsKey(Docs.str(p, "field"))) {
                out.put(Docs.str(p, "field"), Docs.str(p, "message"));
            }
        }
        return out;
    }

    /** A truck can be saved once the backend has checked it and found nothing, and its name is good. */
    public static boolean canSave(boolean checked, List<Map<String, Object>> problems, String nameProblem) {
        return checked && problems.isEmpty() && nameProblem == null;
    }

    /** The truck as it is saved: the draft with its name trimmed. */
    public static Map<String, Object> trimmed(Map<String, Object> draft) {
        return Docs.with(draft, "name", Js.trim(Docs.str(draft, "name", "")));
    }

    /** "Usable volume 3,898 ft³" or "Usable volume 110.4 m³". */
    public static String usableVolumeText(double volumeM3, String lengthUnit) {
        return "Usable volume " + ("in".equals(lengthUnit) || "ft".equals(lengthUnit)
                ? Js.grouped(volumeM3 / 0.028316846592, 0) + " ft³"
                : Js.toFixed(volumeM3, 1) + " m³");
    }

    /** The names of the trucks of the project. */
    public static List<String> names(List<Map<String, Object>> trucks) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> t : trucks) {
            out.add(Docs.str(t, "name"));
        }
        return out;
    }

    /** The problems of an answer of the truck check; none when the answer has none. */
    public static List<Map<String, Object>> problemsOf(Map<String, Object> answer) {
        return Docs.maps(answer, "problems");
    }

    /** The blocker of the Optimize button, see {@link Store#optimizeBlocker}. */
    public static String blocker(AppState s) {
        return Store.optimizeBlocker(s);
    }
}
