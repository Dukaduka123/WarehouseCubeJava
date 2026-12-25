package com.warehousecube.ui.freight;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Units;
import com.warehousecube.ui.wh.Tracks;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What the import dialog works out from the backend's reading of a file and the user's choices. */
final class ImportModel {
    private ImportModel() {
    }

    /** The names of the units as the selects show them: "Inches (in)". */
    static final Map<String, String> UNIT_NAME = unitNames();

    private static Map<String, String> unitNames() {
        Map<String, String> m = new LinkedHashMap<>();
        for (Units.Option u : Units.LENGTH_UNITS) {
            m.put(u.key(), u.label() + " (" + u.key() + ")");
        }
        for (Units.Option u : Units.WEIGHT_UNITS) {
            m.put(u.key(), u.label() + " (" + u.key() + ")");
        }
        return m;
    }

    static String unitName(String key) {
        String name = UNIT_NAME.get(key);
        return name != null ? name : key;
    }

    /** The units a file may be in: the backend's list, or the built-in one. */
    static List<String> unitKeys(Map<String, Object> boot, String key, List<Units.Option> otherwise) {
        List<String> out = new ArrayList<>();
        if (boot != null && boot.get(key) != null) {
            for (Object u : Docs.list(boot, key)) {
                out.add(String.valueOf(u));
            }
        } else {
            for (Units.Option u : otherwise) {
                out.add(u.key());
            }
        }
        return out;
    }

    /** What the user chose so far. Null means "not chosen": the backend then decides. */
    static final class Choices {
        String sheet;
        Map<String, Object> mapping;
        String lengthUnit;
        String weightUnit;
        Map<String, Object> overrides = new LinkedHashMap<>();
    }

    /** The choices as the backend takes them: only what was chosen is sent. */
    static Map<String, Object> options(String token, Choices c) {
        Map<String, Object> out = Docs.of("token", token);
        if (c.sheet != null) {
            out.put("sheet", c.sheet);
        }
        if (c.mapping != null) {
            out.put("mapping", c.mapping);
        }
        if (c.lengthUnit != null) {
            out.put("length_unit", c.lengthUnit);
        }
        if (c.weightUnit != null) {
            out.put("weight_unit", c.weightUnit);
        }
        if (!c.overrides.isEmpty()) {
            out.put("overrides", c.overrides);
        }
        return out;
    }

    /** Another sheet: the columns are matched anew and the corrections are dropped. */
    static void chooseSheet(Choices c, String sheet) {
        c.sheet = sheet;
        c.mapping = null;
        c.overrides = new LinkedHashMap<>();
    }

    /** A column for a field (empty: none). The matching the backend suggested stays for the other fields. */
    static void chooseColumn(Choices c, Map<String, Object> preview, String field, String column) {
        Map<String, Object> next = new LinkedHashMap<>(Docs.map(preview, "mapping"));
        if (c.mapping != null) {
            next.putAll(c.mapping);
        }
        next.put(field, column == null || column.isEmpty() ? null : column);
        c.mapping = next;
    }

    /** A corrected cell: the text for a field of a row of the file. */
    static void override(Choices c, long row, String field, String text) {
        Map<String, Object> next = new LinkedHashMap<>(c.overrides);
        String key = Long.toString(row);
        Map<String, Object> ofRow = new LinkedHashMap<>(c.overrides.get(key) == null ? Map.of() : Docs.map(c.overrides.get(key)));
        ofRow.put(field, text);
        next.put(key, ofRow);
        c.overrides = next;
    }

    /** The fields that can be matched: the ones the backend lists with the file, or the ones it listed at start-up. */
    static List<Map<String, Object>> fields(Map<String, Object> preview, Map<String, Object> boot) {
        if (preview != null && preview.get("fields") != null) {
            return Docs.maps(preview, "fields");
        }
        if (boot != null && boot.get("import_fields") != null) {
            return Docs.maps(boot, "import_fields");
        }
        return List.of();
    }

    /** Fields under one heading. */
    record Group(String name, List<Map<String, Object>> fields) {
    }

    /** The fields by the group they belong to, groups and fields in the order listed. A field without a group goes under "Columns". */
    static List<Group> groups(List<Map<String, Object>> fields) {
        List<Group> out = new ArrayList<>();
        for (Map<String, Object> f : fields) {
            String name = Docs.str(f, "group", "Columns");
            Group g = null;
            for (Group x : out) {
                if (x.name().equals(name)) {
                    g = x;
                    break;
                }
            }
            if (g == null) {
                g = new Group(name, new ArrayList<>());
                out.add(g);
            }
            g.fields().add(f);
        }
        return out;
    }

    static boolean truthy(Object v) {
        if (v == null || Boolean.FALSE.equals(v)) {
            return false;
        }
        if (v instanceof Number n) {
            return n.doubleValue() != 0 && !Double.isNaN(n.doubleValue());
        }
        return !(v instanceof CharSequence s) || s.length() > 0;
    }

    static long count(Map<String, Object> summary, String key) {
        return Docs.integer(summary, key, 0);
    }

    /** Where the import stands. {@code why}: the reason it cannot be done yet, or null. */
    record Status(boolean needsLength, boolean weightMapped, boolean needsWeight, boolean needMapping, boolean ready, boolean mustChooseAppend,
            boolean canImport, String why) {
    }

    /**
     * Where the import stands for a reading of the file. {@code existing}: the records the project
     * has already; {@code append}: add to them (true), replace them (false) or not chosen (null).
     */
    static Status status(Map<String, Object> preview, List<Map<String, Object>> fields, int existing, Boolean append, boolean skipInvalid,
            boolean loading, boolean committing) {
        Map<String, Object> s = Docs.map(preview, "summary");
        List<Object> needs = Docs.list(preview, "needs");
        List<Object> missing = Docs.list(preview, "missing_required");
        boolean needsLength = preview.get("length_unit") == null;
        boolean weightMapped = truthy(Docs.map(preview, "mapping").get("weight")) || needs.contains("weight_unit");
        boolean needsWeight = preview.get("weight_unit") == null && weightMapped;
        boolean needMapping = needs.contains("mapping") || !missing.isEmpty();
        boolean ready = needs.isEmpty() && missing.isEmpty();
        boolean mustChooseAppend = existing > 0 && append == null;
        long valid = count(s, "valid");
        long invalid = count(s, "invalid");
        boolean canImport = ready && !loading && !committing && valid > 0 && (invalid == 0 || skipInvalid) && !mustChooseAppend;
        String why;
        if (!ready) {
            if (needsLength) {
                why = "Choose the unit of the size columns.";
            } else if (needsWeight) {
                why = "Choose the unit of the weight column.";
            } else {
                List<String> labels = new ArrayList<>();
                for (Object k : missing) {
                    Map<String, Object> f = Docs.byKey(fields, "key", k);
                    String label = f == null ? null : Docs.str(f, "label");
                    labels.add(label != null ? label : String.valueOf(k));
                }
                String joined = String.join(", ", labels);
                why = "Choose a column for: " + (joined.isEmpty() ? "the required fields" : joined) + ".";
            }
        } else if (valid == 0) {
            why = "No row can be imported yet.";
        } else if (invalid > 0 && !skipInvalid) {
            why = Format.plural(invalid, "row") + " " + (invalid == 1 ? "has" : "have") + " errors: correct " + (invalid == 1 ? "it" : "them")
                    + " below, or import the valid rows only.";
        } else if (mustChooseAppend) {
            why = "Choose whether to replace the current freight or add to it.";
        } else {
            why = null;
        }
        return new Status(needsLength, weightMapped, needsWeight, needMapping, ready, mustChooseAppend, canImport, why);
    }

    /** The words of the button that imports: "Import 28 records", or "Import" while nothing can be imported. */
    static String commitText(Map<String, Object> preview, Status status, boolean skipInvalid) {
        Map<String, Object> s = Docs.map(preview, "summary");
        long valid = count(s, "valid");
        if (!status.ready() || valid <= 0) {
            return "Import";
        }
        return "Import " + Format.plural(count(s, "invalid") > 0 && skipInvalid ? valid : count(s, "records"), "record");
    }

    /** The rows the preview shows: all of them, or only those that are not in order. */
    static List<Map<String, Object>> rows(Map<String, Object> preview, boolean onlyProblems) {
        List<Map<String, Object>> rows = Docs.maps(preview, "rows");
        return onlyProblems ? Docs.filter(rows, r -> !"ok".equals(r.get("status"))) : rows;
    }

    /** The matched fields, in the order the backend lists them; fields with an error somewhere are always shown. At most eleven. */
    static List<Map<String, Object>> columns(Map<String, Object> preview, List<Map<String, Object>> fields) {
        Set<Object> withErrors = new HashSet<>();
        for (Map<String, Object> r : Docs.maps(preview, "rows")) {
            for (Map<String, Object> e : Docs.maps(r, "errors")) {
                withErrors.add(e.get("field"));
            }
        }
        Map<String, Object> mapping = Docs.map(preview, "mapping");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> f : fields) {
            if (out.size() == 11) {
                break;
            }
            if (mapping.get(Docs.str(f, "key")) != null || withErrors.contains(f.get("key"))) {
                out.add(f);
            }
        }
        return out;
    }

    /** The tracks of the preview table: row number, status, the columns (names and descriptions wider), what to check. */
    static List<Tracks.Track> tracks(List<Map<String, Object>> columns) {
        List<Tracks.Track> out = new ArrayList<>();
        out.add(Tracks.px(56));
        out.add(Tracks.px(72));
        for (Map<String, Object> c : columns) {
            String key = Docs.str(c, "key");
            out.add("name".equals(key) || "description".equals(key) ? Tracks.flex(112, 1.6) : Tracks.flex(72, 1));
        }
        out.add(Tracks.flex(192, 2.2));
        return out;
    }

    /** The narrowest the preview table gets before it scrolls sideways. */
    static double minWidth(int columns) {
        return (columns * 5.5 + 22) * 16;
    }

    /** What the preview says when it has no rows to show. */
    static String emptyText(Map<String, Object> preview, boolean onlyProblems) {
        if (!Docs.list(preview, "needs").isEmpty() || !Docs.list(preview, "missing_required").isEmpty()) {
            return "The rows appear here once the units and the required columns are chosen.";
        }
        return onlyProblems ? "No row has a problem." : "The file has no data rows.";
    }

    /** The status of a row in a word. */
    static String statusWord(String status) {
        if ("error".equals(status)) {
            return "Error";
        }
        if ("pending".equals(status)) {
            return "Waiting";
        }
        if ("warning".equals(status)) {
            return "Check";
        }
        return "OK";
    }

    /** The error of a row for a field, or null. When a field has several, the last one counts. */
    static Map<String, Object> errorOf(Map<String, Object> row, String field) {
        Map<String, Object> hit = null;
        for (Map<String, Object> e : Docs.maps(row, "errors")) {
            if (field.equals(e.get("field"))) {
                hit = e;
            }
        }
        return hit;
    }

    /** The text of a cell as it stands in the file. */
    static String raw(Map<String, Object> row, String field) {
        Map<String, Object> raw = Docs.map(row, "raw");
        Object v = raw == null ? null : raw.get(field);
        return v == null ? "" : v.toString();
    }

    /** Everything to check about a row: its errors, then its warnings. */
    static List<String> notes(Map<String, Object> row) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> e : Docs.maps(row, "errors")) {
            out.add(Docs.str(e, "message", ""));
        }
        for (Map<String, Object> w : Docs.maps(row, "warnings")) {
            out.add(Docs.str(w, "message", ""));
        }
        return out;
    }

    /** Up to three messages about the file as a whole. */
    static List<String> fileIssues(Map<String, Object> preview) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> i : Docs.maps(preview, "issues")) {
            if (i.get("row") == null) {
                if (out.size() == 3) {
                    break;
                }
                out.add(Docs.str(i, "message", ""));
            }
        }
        return out;
    }

    /** "2 rows with errors left out: 3, 9", with the first twelve row numbers; null when no row was left out. */
    static String skippedText(List<Object> skippedRows) {
        if (skippedRows == null || skippedRows.isEmpty()) {
            return null;
        }
        List<String> shown = new ArrayList<>();
        for (Object r : skippedRows.subList(0, Math.min(12, skippedRows.size()))) {
            shown.add(r instanceof Number n ? Js.str(n.doubleValue()) : String.valueOf(r));
        }
        return Format.plural(skippedRows.size(), "row") + " with errors left out: " + String.join(", ", shown) + (skippedRows.size() > 12 ? "…" : "");
    }

    /**
     * Does what was read touch packing progress or pallets? Then the backend merges it into the
     * project, so that no box is assigned twice.
     */
    static boolean isWarehouse(Map<String, Object> result, Map<String, Object> project) {
        if (!Docs.list(result, "pallets").isEmpty()) {
            return true;
        }
        for (Map<String, Object> l : Docs.maps(result, "lines")) {
            if (Docs.num(l, "qty_packed", 0) > 0) {
                return true;
            }
        }
        return !Docs.list(project, "pallets").isEmpty();
    }

    /** Add to the freight that is there ("update") or put the file in its place ("replace"). */
    static String mode(Boolean append, int current) {
        return Boolean.TRUE.equals(append) && current > 0 ? "update" : "replace";
    }

    /** The freight after an import without packing or pallet data. */
    static List<Map<String, Object>> merged(Boolean append, List<Map<String, Object>> current, List<Map<String, Object>> imported) {
        if (Boolean.TRUE.equals(append) && !current.isEmpty()) {
            List<Map<String, Object>> out = new ArrayList<>(current);
            out.addAll(imported);
            return out;
        }
        return imported;
    }

    /** "28 records imported (774 units)" */
    static String importedText(List<Map<String, Object>> imported) {
        double units = 0;
        for (Map<String, Object> l : imported) {
            units += Docs.num(l, "quantity", 0);
        }
        return Format.plural(imported.size(), "record") + " imported (" + Format.plural(units, "unit") + ")";
    }

    /** "Current freight (6 records):" */
    static String existingText(int existing) {
        return "Current freight (" + Format.plural(existing, "record") + "):";
    }

    /** "Import valid rows only (5 of 6)" */
    static String skipText(Map<String, Object> summary) {
        return "Import valid rows only (" + Format.count(count(summary, "valid")) + " of " + Format.count(count(summary, "records")) + ")";
    }
}
