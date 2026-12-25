package com.warehousecube.ui.freight;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Freight: what was ordered, what is packed, what is still in packing. Statuses come from
 * quantities; a line is Packed when every box of it is.
 */
final class FreightStatusModel {
    private FreightStatusModel() {
    }

    /** No more rows than this are shown at once; the buttons still act on every selected row. */
    static final int MAX_ROWS = 400;

    /** How many boxes of each record stand on pallets. */
    static Map<String, Double> onPallets(List<Map<String, Object>> pallets) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (Map<String, Object> p : pallets) {
            for (Map<String, Object> c : Docs.maps(p, "contents")) {
                out.merge(Docs.str(c, "line_id"), Docs.num(c, "count", 0), Double::sum);
            }
        }
        return out;
    }

    /** The labels of the pallets each record stands on, in the order of the pallets. */
    static Map<String, List<String>> palletsOf(List<Map<String, Object>> pallets) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Map<String, Object> p : pallets) {
            for (Map<String, Object> c : Docs.maps(p, "contents")) {
                out.computeIfAbsent(Docs.str(c, "line_id"), k -> new ArrayList<>()).add(Docs.str(p, "label", ""));
            }
        }
        return out;
    }

    static boolean isPacked(Map<String, Object> line) {
        return Docs.num(line, "qty_packed", 0) >= Docs.num(line, "quantity", 0);
    }

    private static boolean has(Object text, String q) {
        return (text == null ? "" : text.toString()).toLowerCase(Locale.ROOT).contains(q);
    }

    /** What is searched for: the text typed, without the blanks around it, in lower case. */
    static String needle(String query) {
        return Js.trim(query).toLowerCase(Locale.ROOT);
    }

    /** The order lines that match the status filter ("all", "in_packing", "packed") and the search. */
    static List<Map<String, Object>> shownLines(List<Map<String, Object>> lines, String filter, String q) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> l : lines) {
            boolean packed = isPacked(l);
            if (filter.equals("packed") && !packed) {
                continue;
            }
            if (filter.equals("in_packing") && packed) {
                continue;
            }
            if (q.isEmpty() || has(l.get("sku"), q) || has(l.get("name"), q) || has(l.get("order_number"), q) || has(l.get("destination"), q)
                    || has(l.get("order_line"), q)) {
                out.add(l);
            }
        }
        return out;
    }

    /** The orders that match the status filter and the search (order number, destinations). */
    static List<Map<String, Object>> shownOrders(Map<String, Object> wh, String filter, String q) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> o : Docs.maps(wh, "orders")) {
            if (!filter.equals("all") && !filter.equals(o.get("status"))) {
                continue;
            }
            boolean hit = q.isEmpty() || has(o.get("order_number"), q);
            if (!hit) {
                for (Object d : Docs.list(o, "destinations")) {
                    if (has(d, q)) {
                        hit = true;
                        break;
                    }
                }
            }
            if (hit) {
                out.add(o);
            }
        }
        return out;
    }

    /** What rows are selected by: the record's id for order lines, the order number for orders. */
    static List<String> ids(boolean byLines, List<Map<String, Object>> shown) {
        List<String> out = new ArrayList<>(shown.size());
        for (Map<String, Object> m : shown) {
            out.add(Docs.str(m, byLines ? "id" : "order_number", ""));
        }
        return out;
    }

    /** The shown rows that are selected, in the order shown. */
    static List<String> chosen(List<String> ids, Set<String> picked) {
        List<String> out = new ArrayList<>();
        for (String id : ids) {
            if (picked.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    static boolean allPicked(List<String> ids, Set<String> picked) {
        return !ids.isEmpty() && picked.containsAll(ids);
    }

    /** The action that marks the chosen rows Packed or In Packing. */
    static Map<String, Object> markAction(boolean byLines, List<String> chosen, String status) {
        return byLines ? Docs.of("type", "set_packed", "line_ids", new ArrayList<Object>(chosen), "status", status)
                : Docs.of("type", "order_status", "orders", new ArrayList<Object>(chosen), "status", status);
    }

    private static final Pattern DECIMAL = Pattern.compile("[+-]?(Infinity|(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?)");
    private static final Pattern HEX = Pattern.compile("0[xX][0-9a-fA-F]+");
    private static final Pattern OCTAL = Pattern.compile("0[oO][0-7]+");
    private static final Pattern BINARY = Pattern.compile("0[bB][01]+");

    /** A text as a number: blank is 0, hexadecimal, octal and binary notation are read, anything else is not a number. */
    static double number(String text) {
        String s = Js.trim(text);
        if (s.isEmpty()) {
            return 0;
        }
        if (HEX.matcher(s).matches()) {
            return new java.math.BigInteger(s.substring(2), 16).doubleValue();
        }
        if (OCTAL.matcher(s).matches()) {
            return new java.math.BigInteger(s.substring(2), 8).doubleValue();
        }
        if (BINARY.matcher(s).matches()) {
            return new java.math.BigInteger(s.substring(2), 2).doubleValue();
        }
        if (!DECIMAL.matcher(s).matches()) {
            return Double.NaN;
        }
        return Double.parseDouble(s);
    }

    /**
     * The quantity typed into a "packed" field, or null when the field goes back to what it
     * showed: nothing typed, not a whole number, or the quantity it had.
     */
    static Long packedEdit(String text, double qtyPacked) {
        double n = number(text);
        if (Js.trim(text).isEmpty() || !Js.isInteger(n) || n == qtyPacked) {
            return null;
        }
        return (long) n;
    }

    static Map<String, Object> packedAction(String lineId, long qty) {
        List<Object> ids = new ArrayList<>();
        ids.add(lineId);
        return Docs.of("type", "set_packed", "line_ids", ids, "qty", qty);
    }

    /** The tooltip of a "packed" field of a record that has boxes on pallets; null otherwise. */
    static String packedTip(double onPallets) {
        return onPallets > 0 ? Js.str(onPallets) + " on pallets: the packed quantity cannot be lower" : null;
    }

    /** A text, or a dash when there is none. */
    static String orDash(Object v) {
        String s = v == null ? "" : v.toString();
        return s.isEmpty() ? "–" : s;
    }

    static String joined(List<?> values) {
        List<String> parts = new ArrayList<>();
        for (Object v : values) {
            parts.add(String.valueOf(v));
        }
        return orDash(String.join(", ", parts));
    }

    /** "3 selected", or the invitation to select. */
    static String pickedText(int picked) {
        return picked > 0 ? Format.count(picked) + " selected" : "Select rows to update them together";
    }

    /** The note under a table that is cut off. */
    static String cutText(int rows) {
        return "Showing the first " + MAX_ROWS + " of " + Format.plural(rows, "row")
                + ". Search or filter to narrow the list; the buttons act on every selected row.";
    }

    /** The share of the boxes that is packed, or null when there are no boxes. */
    static Double packedShare(Map<String, Object> totals) {
        if (totals == null || !(Docs.num(totals, "boxes", 0) > 0)) {
            return null;
        }
        return Docs.num(totals, "packed", 0) / Docs.num(totals, "boxes", 0);
    }
}
