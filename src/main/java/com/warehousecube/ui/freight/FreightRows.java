package com.warehousecube.ui.freight;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Project;
import com.warehousecube.ui.lib.Units;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Which records the freight table shows and in what order, and the words around the table. */
final class FreightRows {
    private FreightRows() {
    }

    /** A column the table is sorted by; {@code dir} is 1 for ascending and -1 for descending. */
    record Sort(String key, int dir) {
    }

    /** What a click on a header does: ascending, then descending, then not sorted. */
    static Sort toggle(Sort sort, String key) {
        if (sort == null || !sort.key().equals(key)) {
            return new Sort(key, 1);
        }
        return sort.dir() == 1 ? new Sort(key, -1) : null;
    }

    /** The messages of the checks, by the record they are about, in the order given. */
    static Map<String, List<Map<String, Object>>> byLine(List<Map<String, Object>> problems) {
        Map<String, List<Map<String, Object>>> out = new LinkedHashMap<>();
        for (Map<String, Object> p : problems) {
            out.computeIfAbsent(Docs.str(p, "line_id"), k -> new ArrayList<>()).add(p);
        }
        return out;
    }

    static boolean hasError(List<Map<String, Object>> problems) {
        if (problems != null) {
            for (Map<String, Object> p : problems) {
                if ("error".equals(p.get("severity"))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The first message about a column: one for the column itself or for the field its name begins with ("weight" for "weight_kg"). */
    static Map<String, Object> fieldProblem(List<Map<String, Object>> problems, String key) {
        if (problems != null) {
            for (Map<String, Object> p : problems) {
                String field = Docs.str(p, "field");
                if (field != null && !field.isEmpty() && (field.equals(key) || key.startsWith(field + "_"))) {
                    return p;
                }
            }
        }
        return null;
    }

    /** Every message about a record, one to a line. */
    static String messages(List<Map<String, Object>> problems) {
        if (problems == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> p : problems) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(Docs.str(p, "message", ""));
        }
        return sb.toString();
    }

    private static boolean truthy(Object v) {
        if (v == null || Boolean.FALSE.equals(v)) {
            return false;
        }
        if (v instanceof Number n) {
            return n.doubleValue() != 0 && !Double.isNaN(n.doubleValue());
        }
        return !(v instanceof CharSequence s) || s.length() > 0;
    }

    private static final String[] SEARCHED = {"sku", "name", "description", "destination", "order_number", "category"};

    static boolean matches(Map<String, Object> line, String q, String filter, Map<String, List<Map<String, Object>>> byLine) {
        if (!q.isEmpty()) {
            boolean hit = false;
            for (String key : SEARCHED) {
                Object t = line.get(key);
                if ((t == null ? "" : t.toString()).toLowerCase(Locale.ROOT).contains(q)) {
                    hit = true;
                    break;
                }
            }
            if (!hit) {
                return false;
            }
        }
        switch (filter) {
            case "attention":
                return byLine.containsKey(Docs.str(line, "id"));
            case "errors":
                return hasError(byLine.get(Docs.str(line, "id")));
            case "no_weight":
                return line.get("weight_kg") == null;
            case "not_stackable":
                return !truthy(line.get("stackable"));
            case "fragile":
                return truthy(line.get("fragile"));
            case "floor_only":
                return truthy(line.get("floor_only"));
            default:
                return true;
        }
    }

    /** How two values of a column compare: unknown values last whichever way the column is sorted, numbers and flags by value, texts as a person reads them. */
    static int compare(Object x, Object y, int dir, NaturalOrder order) {
        if (x == null && y == null) {
            return 0;
        }
        if (x == null) {
            return 1;
        }
        if (y == null) {
            return -1;
        }
        if (x instanceof Number a && y instanceof Number b) {
            return sign(a.doubleValue() - b.doubleValue()) * dir;
        }
        if (x instanceof Boolean a && y instanceof Boolean b) {
            return ((a ? 1 : 0) - (b ? 1 : 0)) * dir;
        }
        return order.compare(FreightColumns.text(x), FreightColumns.text(y)) * dir;
    }

    private static int sign(double d) {
        return d < 0 ? -1 : d > 0 ? 1 : 0;
    }

    /**
     * The records the table shows: those that match the search (SKU, name, description,
     * destination, order number and category, whatever the case) and the filter, sorted by the
     * chosen column. Records that compare the same keep the order of the freight list.
     */
    static List<Map<String, Object>> rows(List<Map<String, Object>> lines, String query, String filter, Sort sort,
            Map<String, List<Map<String, Object>>> byLine, Locale locale) {
        String q = Js.trim(query).toLowerCase(Locale.ROOT);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> l : lines) {
            if (matches(l, q, filter, byLine)) {
                out.add(l);
            }
        }
        if (sort != null) {
            NaturalOrder order = new NaturalOrder(locale);
            out.sort((a, b) -> compare(a.get(sort.key()), b.get(sort.key()), sort.dir(), order));
        }
        return out;
    }

    /** "28 records · 774 units · 3,842 ft³ · known weight 43,549 lb · 2 records without weight" */
    static String summary(List<Map<String, Object>> lines, String lengthUnit, String weightUnit) {
        Project.FreightTotals t = Project.freightTotals(lines);
        String weight = t.missingWeightRecords() == t.records() && t.records() > 0 ? "unknown" : Units.formatWeight(t.knownWeightKg(), weightUnit);
        return Format.plural(t.records(), "record") + " · " + Format.plural(t.units(), "unit") + " · " + Units.formatVolume(t.volumeM3(), lengthUnit)
                + " · known weight " + weight
                + (t.missingWeightRecords() > 0 ? " · " + Format.plural(t.missingWeightRecords(), "record") + " without weight" : "");
    }

    /** The words after the summary. */
    static String unitsNote(String lengthUnit, String weightUnit) {
        return " Sizes in " + lengthUnit + ", weights in " + weightUnit + ". Click a cell to change it.";
    }

    /** "3 records need attention" / "1 record needs attention" */
    static String attentionText(int records) {
        return Format.plural(records, "record") + " need" + (records == 1 ? "s" : "") + " attention";
    }

    /** "12 of 340 shown", or nothing when every record is shown. */
    static String shownText(int shown, int all) {
        return shown == all ? "" : Format.count(shown) + " of " + Format.count(all) + " shown";
    }

    /** What the question before removing all freight says. */
    static String clearQuestion(int records, boolean hasPlans) {
        return Format.plural(records, "record") + " will be removed from this project." + (hasPlans ? " The plan will be outdated." : "");
    }

    /** The name of the remove button of a record, for screen readers. */
    static String removeLabel(Map<String, Object> line) {
        String sku = Docs.str(line, "sku", "");
        String name = Docs.str(line, "name", "");
        return "Remove " + (!sku.isEmpty() ? sku : !name.isEmpty() ? name : "this record");
    }

    /** The name of a header's sort button, for screen readers. */
    static String sortLabel(FreightColumns.Column col, Sort sort) {
        boolean on = sort != null && sort.key().equals(col.key());
        return col.label() + (on ? (sort.dir() == 1 ? ", sorted ascending" : ", sorted descending") : "") + ". Click to sort";
    }

    /** The choices of the Type column: the backend's freight types, or the built-in ones when it names none. */
    static List<String[]> typeOptions(Map<String, Object> boot) {
        List<String[]> out = new ArrayList<>();
        for (Map<String, Object> t : Docs.maps(boot, "freight_types")) {
            out.add(new String[] {Docs.str(t, "key"), Docs.str(t, "label")});
        }
        if (out.isEmpty()) {
            com.warehousecube.ui.lib.Colors.TYPE_LABELS.forEach((k, v) -> out.add(new String[] {k, v}));
        }
        return out;
    }
}
