package com.warehousecube.io;

import com.warehousecube.core.Planner;
import com.warehousecube.core.Values;
import com.warehousecube.core.Warehouse;
import com.warehousecube.util.Py;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;

/**
 * Reports of loading plans: PDF, Excel, CSV and a printable page.
 *
 * <p>Every figure comes from the plan as it was checked. Weight figures are left out, and the
 * report says why, when the weights of the loaded freight are not all known.
 */
public final class Exports {
    private Exports() {
    }

    public static final Map<String, Double> CM_PER = ordered("in", 2.54, "ft", 30.48, "cm", 1.0, "mm", 0.1, "m", 100.0);
    public static final Map<String, Double> KG_PER = ordered("lb", 0.45359237, "kg", 1.0);
    public static final Map<String, Integer> LEN_DECIMALS = ordered("in", 1, "ft", 2, "cm", 1, "mm", 0, "m", 2);
    public static final String DISCLAIMER = "Planning aid. This report is not a certification of cargo securement, "
            + "road safety or legal axle weights. The result is the best valid plan found within the search limits, not "
            + "a proven optimum.";
    public static final Map<String, String> TURN = ordered("none", "As entered", "spun", "Quarter turn on the floor",
            "side", "On its side", "end", "On its end");
    public static final List<String> STEP_HEADER = List.of("Step", "SKU", "Description", "Size as placed (L x W x H)",
            "Weight", "Orientation", "Position", "Instruction", "Handling notes and warnings");
    public static final String PALLET_DISCLAIMER = "Planning aid. It does not replace approved cargo securement "
            + "procedures, equipment operating requirements or warehouse safety policies. A plan that fits is not thereby "
            + "safe. Figures marked estimate, proposed or forecast are not measurements.";
    public static final List<String> LOAD_HEADER = List.of("Step", "Pallet label", "Status", "Level", "Stands on",
            "Carries", "Stack check", "Position", "Outline (L x W x H)", "Turned", "Gross weight", "Destination", "Boxes",
            "Warnings", "Engine note");

    private static final Map<String, String> DIMS = ordered("measured", "measured", "arrangement", "confirmed arrangement",
            "estimate", "estimate", "measured_height", "measured height", "empty", "empty", "unknown", "not known",
            "forecast", "forecast", "proposed", "proposed");
    private static final Map<String, String> KIND = ordered("loaded", "Loaded", "ready", "Ready to load", "in_packing",
            "In packing (forecast)", "forecast", "Future pallet (forecast)");

    /** The name of the application as the reports state it. */
    static final String APPLICATION = "WarehouseCubeApp";
    static final String VERSION = Storage.APP_VERSION;

    // ------------------------------------------------------------------- what is handed in
    /** May another pallet be set on this one, and how heavy: the pallet arranging module's answer. */
    @FunctionalInterface
    public interface StackCapacity {
        /** {@code {"kg": ..., "status": "verified" | "unverified" | "no", "reason": ...}} */
        Map<String, Object> of(Map<String, Object> project, Map<String, Object> pallet, Map<String, Object> view);
    }

    /** The figures of the Results section: the pallet loading module's answer. */
    @FunctionalInterface
    public interface LoadResults {
        Map<String, Object> of(Map<String, Object> project);
    }

    private static volatile StackCapacity stackCapacity;
    private static volatile LoadResults loadResults;

    /**
     * Hands in the two questions the pallet workbook asks of the pallet arranging and the pallet
     * loading modules. Called once at start-up.
     */
    public static void wire(StackCapacity capacity, LoadResults results) {
        stackCapacity = capacity;
        loadResults = results;
    }

    /** The time printed on the reports (local time, to the minute). */
    static volatile Supplier<LocalDateTime> clock = LocalDateTime::now;

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);

    static String stamp() {
        return STAMP.format(clock.get());
    }

    // ----------------------------------------------------------------------------- reading
    @SuppressWarnings("unchecked")
    private static <K, V> Map<K, V> ordered(Object... kv) {
        Map<K, V> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((K) kv[i], (V) kv[i + 1]);
        }
        return Collections.unmodifiableMap(m);
    }

    /** The value under a key that must be there. */
    static Object at(Map<String, Object> m, String key) {
        if (!m.containsKey(key)) {
            throw new NoSuchElementException(key);
        }
        return m.get(key);
    }

    static Map<String, Object> mapAt(Map<String, Object> m, String key) {
        return Py.map(at(m, key));
    }

    static List<Map<String, Object>> mapsAt(Map<String, Object> m, String key) {
        return Py.maps(at(m, key));
    }

    static String str(Object v) {
        return Values.str(v);
    }

    /** A number or anything else as the key of a set: 1, 1.0 and true are the same key. */
    private static Object key(Object v) {
        if (v instanceof Boolean || v instanceof Number) {
            return Values.dbl(v);
        }
        return v;
    }

    private static int index(Object v) {
        return Math.toIntExact((Long) v);
    }

    /** The entries of a list, the characters of a text, the keys of a record. */
    static List<Object> each(Object v) {
        if (v instanceof List<?> l) {
            return new ArrayList<>(l);
        }
        if (v instanceof String s) {
            List<Object> out = new ArrayList<>();
            s.codePoints().forEach(c -> out.add(new String(Character.toChars(c))));
            return out;
        }
        if (v instanceof Map<?, ?> m) {
            return new ArrayList<>(m.keySet());
        }
        throw new ClassCastException("not a list: " + Values.repr(v));
    }

    /** Texts joined with a separator; anything that is not text cannot be joined. */
    static String join(String separator, Object texts) {
        StringBuilder b = new StringBuilder();
        boolean first = true;
        for (Object t : each(texts)) {
            if (!first) {
                b.append(separator);
            }
            first = false;
            b.append((String) t);
        }
        return b.toString();
    }

    /** A whole number with thousands separators; a float keeps its decimals. */
    static String grouped(Object v) {
        if (v instanceof Boolean b) {
            return b ? "1" : "0";
        }
        if (Py.isInt(v)) {
            if (v instanceof java.math.BigInteger big) {
                return String.format(Locale.ROOT, "%,d", big);
            }
            return Py.grouped(((Number) v).longValue());
        }
        String s = Py.repr(((Number) v).doubleValue());
        if (s.indexOf('e') >= 0 || s.indexOf('n') >= 0) {
            return s;
        }
        boolean neg = s.startsWith("-");
        int dot = s.indexOf('.');
        String whole = s.substring(neg ? 1 : 0, dot);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < whole.length(); i++) {
            if (i > 0 && (whole.length() - i) % 3 == 0) {
                b.append(',');
            }
            b.append(whole.charAt(i));
        }
        return (neg ? "-" : "") + b + s.substring(dot);
    }

    /** Text safe inside a page: {@code & < > " '} are written as entities. */
    static String esc(Object text) {
        String s = (String) text;
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&#x27;");
    }

    // ------------------------------------------------------------------------------- units
    /** The units a report is written in, and its figures in those units. */
    public static final class Units {
        public final String length;
        public final String weight;
        public final boolean imperial;

        public Units(Map<String, Object> units) {
            Object l = units == null ? null : units.get("length");
            Object w = units == null ? null : units.get("weight");
            this.length = l instanceof String s && CM_PER.containsKey(s) ? s : "in";
            this.weight = w instanceof String s && KG_PER.containsKey(s) ? s : "lb";
            this.imperial = length.equals("in") || length.equals("ft");
        }

        public Double len(Object cm) {
            return cm == null ? null : (Double) Py.round(Values.dbl(cm) / CM_PER.get(length), LEN_DECIMALS.get(length));
        }

        public Double wt(Object kg) {
            return kg == null ? null : (Double) Py.round(Values.dbl(kg) / KG_PER.get(weight), 1);
        }

        /** Cubic feet to one decimal, or cubic metres to two (a whole number of cubic metres stays whole). */
        public Object vol(Object m3) {
            if (m3 == null) {
                return null;
            }
            return imperial ? (Object) Py.round(Values.dbl(m3) / 0.028316846592, 1) : Values.round(m3, 2);
        }

        public String volUnit() {
            return imperial ? "ft\u00b3" : "m\u00b3";
        }

        public String lenText(Object cm) {
            return cm == null ? "-" : Py.general(len(cm)) + " " + length;
        }

        public String wtText(Object kg) {
            return kg == null ? "not known" : (Py.grouped(wt(kg), 1) + " " + weight).replace(".0 ", " ");
        }

        public String volText(Object m3) {
            return m3 == null ? "-" : grouped(vol(m3)) + " " + volUnit();
        }

        public String dims(Object l, Object w, Object h) {
            return Py.general(len(l)) + " x " + Py.general(len(w)) + " x " + Py.general(len(h)) + " " + length;
        }
    }

    public static String pct(Object v) {
        return v == null ? "-" : Py.fixed(Values.dbl(v) * 100, 1) + "%";
    }

    /** The plans to report on, in the order of their load numbers. */
    public static List<Map<String, Object>> selectedPlans(Map<String, Object> project, Object planIds) {
        List<Map<String, Object>> plans = new ArrayList<>(
                Py.truthy(project.get("plans")) ? Py.maps(project.get("plans")) : List.of());
        if (Py.truthy(planIds)) {
            Set<Object> wanted = new HashSet<>();
            for (Object id : each(planIds)) {
                wanted.add(key(id));
            }
            List<Map<String, Object>> chosen = new ArrayList<>();
            for (Map<String, Object> p : plans) {
                if (wanted.contains(key(p.get("id")))) {
                    chosen.add(p);
                }
            }
            plans = chosen;
        }
        if (plans.isEmpty()) {
            throw new IllegalArgumentException("There is no loading plan to export. Optimize the load first.");
        }
        plans.sort((a, b) -> {
            Object x = a.containsKey("load_number") ? a.get("load_number") : 0L;
            Object y = b.containsKey("load_number") ? b.get("load_number") : 0L;
            return Values.lt(x, y) ? -1 : Values.lt(y, x) ? 1 : 0;
        });
        return plans;
    }

    private static List<Object> pair(Object a, Object b) {
        return Py.listOf(a, b);
    }

    public static List<List<Object>> truckRows(Map<String, Object> plan, Units u) {
        Map<String, Object> t = mapAt(plan, "truck");
        List<List<Object>> rows = new ArrayList<>();
        rows.add(pair("Truck", Py.or(at(t, "name"), "-")));
        rows.add(pair("Dimensions are", Py.truthy(at(t, "verified")) ? "Verified against the equipment"
                : Py.truthy(at(t, "preset")) ? "Typical preset values - NOT verified"
                : "Entered by hand - not marked as verified"));
        rows.add(pair("Interior length x width x height", u.dims(at(t, "length_cm"), at(t, "width_cm"), at(t, "height_cm"))));
        rows.add(pair("Door width x height", u.lenText(Py.or(at(t, "door_width_cm"), at(t, "width_cm"))) + " x "
                + u.lenText(Py.or(at(t, "door_height_cm"), at(t, "height_cm")))));
        rows.add(pair("Maximum payload", Py.truthy(at(t, "max_payload_kg")) ? u.wtText(at(t, "max_payload_kg")) : "not set"));
        if (Py.truthy(at(t, "clearance_top_cm")) || Py.truthy(at(t, "clearance_rear_cm"))) {
            rows.add(pair("Clearance kept free (top / rear)", u.lenText(at(t, "clearance_top_cm")) + " / "
                    + u.lenText(at(t, "clearance_rear_cm"))));
        }
        if (Py.truthy(at(t, "structures"))) {
            List<Object> names = new ArrayList<>();
            for (Map<String, Object> s : mapsAt(t, "structures")) {
                Object name = at(s, "name");
                names.add(Py.truthy(name) ? name : ((String) at(s, "kind")).replace("_", " "));
            }
            rows.add(pair("Built-in structures", join(", ", names)));
        }
        if (Py.truthy(at(t, "axle_count"))) {
            rows.add(pair("Axles", str(at(t, "axle_count"))));
        }
        if (Py.truthy(at(t, "note"))) {
            rows.add(pair("Note", at(t, "note")));
        }
        return rows;
    }

    public static List<List<Object>> summaryRows(Map<String, Object> plan, Units u) {
        Map<String, Object> s = mapAt(plan, "summary");
        List<List<Object>> rows = new ArrayList<>();
        rows.add(pair("Validation", Py.truthy(at(plan, "valid")) ? "PASSED all checks" : "FAILED - do not use this plan"));
        rows.add(pair("Cube utilization", pct(at(s, "cube_utilization"))));
        rows.add(pair("Usable volume", u.volText(at(s, "usable_volume_m3"))));
        rows.add(pair("Loaded volume", u.volText(at(s, "loaded_volume_m3"))));
        rows.add(pair("Remaining volume", u.volText(at(s, "remaining_volume_m3"))));
        rows.add(pair("Freight units offered", grouped(at(s, "total_units"))));
        rows.add(pair("Freight units loaded", grouped(at(s, "loaded_units"))));
        rows.add(pair("Freight units not loaded", grouped(at(s, "unplaced_units"))));
        if (Py.eq(at(s, "weight_status"), "known")) {
            rows.add(pair("Loaded weight", u.wtText(at(s, "loaded_weight_kg"))));
            if (Py.truthy(at(s, "max_payload_kg"))) {
                rows.add(pair("Payload utilization", pct(at(s, "payload_utilization"))));
                rows.add(pair("Remaining payload", u.wtText(at(s, "remaining_payload_kg"))));
            }
            if (Py.truthy(at(s, "front_rear"))) {
                Map<String, Object> fr = mapAt(s, "front_rear");
                rows.add(pair("Weight front half / rear half", str(at(fr, "front_pct")) + "% / " + str(at(fr, "rear_pct")) + "%"));
                Map<String, Object> lr = mapAt(s, "left_right");
                rows.add(pair("Weight left / right", str(at(lr, "left_pct")) + "% / " + str(at(lr, "right_pct")) + "%"));
            }
        } else {
            String known = Py.eq(at(s, "weight_status"), "unknown") ? ""
                    : " Known weight on the plan: " + u.wtText(at(s, "loaded_weight_kg")) + " (the real load is heavier).";
            rows.add(pair("Weight", "GEOMETRY-ONLY PLAN: " + grouped(at(s, "unknown_weight_units"))
                    + " loaded units have no known weight. Payload, stacking weight and balance are not verified." + known));
        }
        rows.add(pair("Trailer length used", u.lenText(at(s, "load_length_cm")) + " (free at the doors: "
                + u.lenText(at(s, "remaining_length_cm")) + ")"));
        rows.add(pair("Search", str(at(s, "mode")) + " / objective " + str(at(s, "objective"))));
        rows.add(pair("Strategy of this plan", Py.or(at(s, "strategy"), "-")));
        rows.add(pair("Optimization runtime", str(at(s, "runtime_s")) + " s"));
        rows.add(pair("Result", at(s, "result_statement")));
        return rows;
    }

    public static Map<String, Object> lineOf(Map<String, Object> plan, Map<String, Object> p) {
        return mapsAt(plan, "lines").get(index(at(p, "line")));
    }

    public static String positionText(Map<String, Object> p, Units u) {
        return Py.general(u.len(at(p, "x"))) + " from front, " + Py.general(u.len(at(p, "y"))) + " from left, "
                + Py.general(u.len(at(p, "z"))) + " up (" + u.length + ")";
    }

    private static Object turn(Object turn) {
        return turn instanceof String s && TURN.containsKey(s) ? TURN.get(s) : turn;
    }

    /** A header and the rows under it. */
    public record Table(List<String> header, List<List<Object>> rows) {
    }

    /** The lines of the project by id, and the ids of the lines that are on a selected plan. */
    private static List<List<Object>> leftOver(Map<String, Object> project, List<Map<String, Object>> plans, Units u,
            boolean perUnit) {
        Set<Object> planned = new HashSet<>();
        for (Map<String, Object> plan : plans) {
            for (Map<String, Object> line : mapsAt(plan, "lines")) {
                planned.add(key(at(line, "id")));
            }
        }
        Map<Object, Map<String, Object>> byId = new HashMap<>();
        if (Py.truthy(project.get("lines"))) {
            for (Map<String, Object> line : Py.maps(project.get("lines"))) {
                byId.put(key(at(line, "id")), line);
            }
        }
        List<List<Object>> rows = new ArrayList<>();
        if (!Py.truthy(project.get("remaining"))) {
            return rows;
        }
        for (Map<String, Object> r : Py.maps(project.get("remaining"))) {
            Map<String, Object> line = byId.get(key(at(r, "line_id")));
            if (Py.truthy(line) && !planned.contains(key(at(line, "id"))) && Values.gt(at(r, "count"), 0L)) {
                if (perUnit) {
                    long count = (Long) at(r, "count");
                    for (long n = 1; n <= count; n++) {
                        rows.add(Py.listOf(str(at(line, "id")) + "#" + n, at(line, "sku"), at(line, "name"), "Not loaded", "",
                                "", "", "", "", "", u.len(at(line, "length_cm")), u.len(at(line, "width_cm")),
                                u.len(at(line, "height_cm")), "", u.wt(at(line, "weight_kg")), at(line, "destination"),
                                at(line, "delivery_stop"), at(line, "order_number"), at(line, "category"), reason(r)));
                    }
                } else {
                    Object l = at(line, "length_cm");
                    Object w = at(line, "width_cm");
                    Object h = at(line, "height_cm");
                    String dims = l != null && w != null && h != null ? u.dims(l, w, h) : "-";
                    rows.add(Py.listOf(at(line, "sku"), at(line, "name"), at(r, "count"), dims, u.wtText(at(line, "weight_kg")),
                            reason(r)));
                }
            }
        }
        return rows;
    }

    /** One row for every freight unit: where it is loaded, or why it is not. */
    public static Table unitRows(Map<String, Object> project, List<Map<String, Object>> plans, Units u) {
        List<String> header = List.of("Unit ID", "SKU", "Description", "Status", "Truck", "Load no.", "Loading step",
                "X from front (" + u.length + ")", "Y from left (" + u.length + ")", "Z from floor (" + u.length + ")",
                "Length along truck (" + u.length + ")", "Width across (" + u.length + ")", "Height (" + u.length + ")",
                "Orientation", "Weight (" + u.weight + ")", "Destination", "Delivery stop", "Order number", "Category",
                "Reason not loaded");
        List<List<Object>> rows = new ArrayList<>();
        for (Map<String, Object> plan : plans) {
            for (Map<String, Object> p : mapsAt(plan, "placements")) {
                Map<String, Object> line = lineOf(plan, p);
                rows.add(Py.listOf(at(p, "unit_id"), at(line, "sku"), at(line, "name"), "Loaded", at(mapAt(plan, "truck"), "name"),
                        at(plan, "load_number"), at(p, "step"), u.len(at(p, "x")), u.len(at(p, "y")), u.len(at(p, "z")),
                        u.len(at(p, "l")), u.len(at(p, "w")), u.len(at(p, "h")), turn(at(p, "turn")),
                        u.wt(at(line, "weight_kg")), at(line, "destination"), at(line, "delivery_stop"),
                        at(line, "order_number"), at(line, "category"), ""));
            }
        }
        // what is on no selected truck: the unused units of the last plan's freight
        Map<String, Object> last = plans.get(plans.size() - 1);
        List<Map<String, Object>> lines = mapsAt(last, "lines");
        List<Object> offsets;
        if (Py.truthy(last.get("unit_offsets"))) {
            offsets = Py.list(last.get("unit_offsets"));
        } else {
            offsets = new ArrayList<>(Collections.nCopies(lines.size(), 0L));
        }
        Map<Object, Set<Object>> used = new HashMap<>();
        for (Map<String, Object> p : mapsAt(last, "placements")) {
            used.computeIfAbsent(key(at(p, "line")), k -> new HashSet<>()).add(key(at(p, "unit")));
        }
        Map<Object, Object> reasons = new HashMap<>();
        for (Map<String, Object> x : mapsAt(last, "unplaced")) {
            reasons.put(key(at(x, "line")), at(x, "reason_text"));
        }
        for (int i = 0; i < lines.size(); i++) {
            Map<String, Object> line = lines.get(i);
            long quantity = quantityOf(at(line, "quantity"));
            Set<Object> taken = used.getOrDefault((double) i, Set.of());
            for (long n = 1; n <= quantity; n++) {
                if (!taken.contains((double) n)) {
                    rows.add(Py.listOf(str(at(line, "id")) + "#" + str(Values.add(n, offsets.get(i))), at(line, "sku"),
                            at(line, "name"), "Not loaded", "", "", "", "", "", "", u.len(at(line, "length_cm")),
                            u.len(at(line, "width_cm")), u.len(at(line, "height_cm")), "", u.wt(at(line, "weight_kg")),
                            at(line, "destination"), at(line, "delivery_stop"), at(line, "order_number"),
                            at(line, "category"), reasons.containsKey((double) i) ? reasons.get((double) i) : "Not loaded"));
                }
            }
        }
        rows.addAll(leftOver(project, plans, u, true));
        return new Table(header, rows);
    }

    private static long quantityOf(Object quantity) {
        if (quantity == null) {
            throw new ClassCastException("a number was expected");
        }
        return Values.toInt(quantity).longValue();
    }

    /** [SKU, description, quantity, dimensions, weight, reason] of what is on no selected truck. */
    public static List<List<Object>> unplacedRows(Map<String, Object> project, List<Map<String, Object>> plans, Units u) {
        Map<String, Object> last = plans.get(plans.size() - 1);
        List<List<Object>> rows = new ArrayList<>();
        for (Map<String, Object> x : mapsAt(last, "unplaced")) {
            Map<String, Object> line = mapsAt(last, "lines").get(index(at(x, "line")));
            rows.add(Py.listOf(at(line, "sku"), at(line, "name"), at(x, "count"),
                    u.dims(at(line, "length_cm"), at(line, "width_cm"), at(line, "height_cm")), u.wtText(at(line, "weight_kg")),
                    at(x, "reason_text")));
        }
        rows.addAll(leftOver(project, plans, u, false));
        return rows;
    }

    public static List<List<Object>> stepRows(Map<String, Object> plan, Units u) {
        List<List<Object>> rows = new ArrayList<>();
        for (Map<String, Object> p : mapsAt(plan, "placements")) {
            Map<String, Object> line = lineOf(plan, p);
            String text = (String) (u.length.equals("in") && Py.truthy(p.get("instruction_in")) ? at(p, "instruction_in")
                    : at(p, "instruction"));
            String[] parts = text.split("\n", -1);
            rows.add(Py.listOf(at(p, "step"), at(line, "sku"), at(line, "name"), u.dims(at(p, "l"), at(p, "w"), at(p, "h")),
                    u.wtText(at(line, "weight_kg")), turn(at(p, "turn")), positionText(p, u),
                    parts.length > 1 ? parts[1] : "", join(" ", at(p, "notes"))));
        }
        return rows;
    }

    // --------------------------------------------------------------------------------- CSV
    /** The freight assignment as a CSV file (UTF-8 with a byte order mark, lines ending in CR LF). */
    public static byte[] csvBytes(Map<String, Object> project, Object planIds, Map<String, Object> units) {
        Units u = new Units(units);
        Table table = unitRows(project, selectedPlans(project, planIds), u);
        StringBuilder b = new StringBuilder("\ufeff");
        csvRow(b, table.header());
        for (List<Object> row : table.rows()) {
            csvRow(b, row);
        }
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void csvRow(StringBuilder b, List<?> row) {
        for (int i = 0; i < row.size(); i++) {
            if (i > 0) {
                b.append(',');
            }
            Object v = row.get(i);
            String field = v == null ? "" : str(v);
            boolean quote = false;
            for (int k = 0; k < field.length() && !quote; k++) {
                char c = field.charAt(k);
                quote = c == ',' || c == '"' || c == '\r' || c == '\n';
            }
            if (row.size() == 1 && field.isEmpty()) {
                quote = true;
            }
            b.append(quote ? "\"" + field.replace("\"", "\"\"") + "\"" : field);
        }
        b.append("\r\n");
    }

    // -------------------------------------------------------------------------------- Excel
    /** The loading report as an Excel workbook of seven sheets. */
    public static byte[] xlsxBytes(Map<String, Object> project, Object planIds, Map<String, Object> units) {
        Units u = new Units(units);
        List<Map<String, Object>> plans = selectedPlans(project, planIds);
        ExportsXlsx wb = new ExportsXlsx();

        List<List<Object>> rows = new ArrayList<>();
        rows.add(Py.listOf("Project", Py.or(project.get("name"), "")));
        rows.add(Py.listOf("Report created", stamp()));
        rows.add(Py.listOf("Application", APPLICATION + " " + VERSION + " (engine "
                + str(plans.get(0).containsKey("engine_version") ? plans.get(0).get("engine_version") : "") + ")"));
        rows.add(Py.listOf("Note", DISCLAIMER));
        rows.add(Py.listOf());
        if (plans.size() > 1) {
            List<Object> loaded = new ArrayList<>();
            List<Object> usable = new ArrayList<>();
            for (Map<String, Object> p : plans) {
                loaded.add(at(mapAt(p, "summary"), "loaded_volume_m3"));
                usable.add(at(mapAt(p, "summary"), "usable_volume_m3"));
            }
            Number total = Values.sum(loaded);
            Number space = Values.sum(usable);
            rows.add(Py.listOf("Truck loads", (long) plans.size()));
            rows.add(Py.listOf("Overall cube utilization", pct(Py.truthy(space) ? Values.dbl(total) / Values.dbl(space) : null)));
            rows.add(Py.listOf("Note on loads", "The number of loads is not the number of vehicles needed."));
            rows.add(Py.listOf());
        }
        for (Map<String, Object> plan : plans) {
            rows.add(Py.listOf("Load " + str(at(plan, "load_number")) + ": " + str(at(mapAt(plan, "truck"), "name"))));
            rows.addAll(summaryRows(plan, u));
            rows.add(Py.listOf());
        }
        wb.sheet("Optimization summary", List.of("Item", "Value"), rows, new int[] {36, 110});
        wb.boldTitles();

        rows = new ArrayList<>();
        for (Map<String, Object> plan : plans) {
            rows.add(Py.listOf("Load " + str(at(plan, "load_number"))));
            rows.addAll(truckRows(plan, u));
            for (Map<String, Object> s : mapsAt(mapAt(plan, "truck"), "structures")) {
                rows.add(Py.listOf("Structure: " + str(Py.or(at(s, "name"), at(s, "kind"))),
                        "at " + u.lenText(at(s, "x_cm")) + " / " + u.lenText(at(s, "y_cm")) + " / " + u.lenText(at(s, "z_cm"))
                                + ", size " + u.dims(at(s, "length_cm"), at(s, "width_cm"), at(s, "height_cm"))));
            }
            rows.add(Py.listOf());
        }
        wb.sheet("Truck information", List.of("Item", "Value"), rows, new int[] {36, 90});

        rows = new ArrayList<>();
        for (Map<String, Object> plan : plans) {
            Map<Object, long[]> counts = new HashMap<>();
            Map<Object, Object> first = new HashMap<>();
            for (Map<String, Object> p : mapsAt(plan, "placements")) {
                Object k = key(at(p, "line"));
                counts.computeIfAbsent(k, x -> new long[1])[0]++;
                first.putIfAbsent(k, at(p, "line"));
            }
            List<Object> keys = new ArrayList<>(first.values());
            keys.sort((a, b) -> Values.lt(a, b) ? -1 : Values.lt(b, a) ? 1 : 0);
            for (Object i : keys) {
                long n = counts.get(key(i))[0];
                Map<String, Object> line = mapsAt(plan, "lines").get(index(i));
                Object kg = at(line, "weight_kg");
                rows.add(Py.listOf(at(plan, "load_number"), at(mapAt(plan, "truck"), "name"), at(line, "sku"), at(line, "name"), n,
                        u.len(at(line, "length_cm")), u.len(at(line, "width_cm")), u.len(at(line, "height_cm")), u.wt(kg),
                        kg == null ? null : u.wt(Values.mul(kg, n)),
                        volume(at(line, "length_cm"), at(line, "width_cm"), at(line, "height_cm"), n),
                        Py.truthy(at(line, "stackable")) ? "yes" : "no", at(line, "rotation"), at(line, "destination"),
                        at(line, "order_number"), at(line, "category")));
            }
        }
        wb.sheet("Loaded freight", List.of("Load no.", "Truck", "SKU", "Description", "Units loaded",
                "Length (" + u.length + ")", "Width (" + u.length + ")", "Height (" + u.length + ")",
                "Unit weight (" + u.weight + ")", "Total weight (" + u.weight + ")", "Volume (m\u00b3)", "Stackable", "Rotation",
                "Destination", "Order number", "Category"), rows, null);

        wb.sheet("Unplaced freight", List.of("SKU", "Description", "Remaining quantity", "Dimensions", "Weight", "Reason"),
                unplacedRows(project, plans, u), new int[] {18, 36, 12, 28, 16, 80});

        rows = new ArrayList<>();
        for (Map<String, Object> plan : plans) {
            for (List<Object> r : stepRows(plan, u)) {
                List<Object> row = Py.listOf(at(plan, "load_number"), at(mapAt(plan, "truck"), "name"));
                row.addAll(r);
                rows.add(row);
            }
        }
        List<String> header = new ArrayList<>(List.of("Load no.", "Truck"));
        header.addAll(STEP_HEADER);
        wb.sheet("Loading sequence", header, rows, new int[] {9, 20, 7, 16, 30, 26, 14, 22, 44, 60, 50});

        Table units_ = unitRows(project, plans, u);
        wb.sheet("Placement coordinates", units_.header(), units_.rows(), null);

        rows = new ArrayList<>();
        for (Map<String, Object> plan : plans) {
            for (Map<String, Object> c : mapsAt(mapAt(plan, "validation"), "checks")) {
                String state = Py.truthy(at(c, "ok")) ? "passed" : "FAILED";
                if (!Py.truthy(at(c, "applies"))) {
                    state = Py.truthy(at(c, "ok")) ? "not verified" : "FAILED";
                }
                rows.add(Py.listOf(at(plan, "load_number"), "Check", state, at(c, "label"), checkNote(c), ""));
            }
            for (Map<String, Object> w : mapsAt(plan, "warnings")) {
                rows.add(Py.listOf(at(plan, "load_number"), "Warning", at(w, "severity"), at(w, "code"), at(w, "message"),
                        Py.or(at(w, "step"), "")));
            }
        }
        wb.sheet("Validation warnings", List.of("Load no.", "Kind", "Result / severity", "Check / code", "Details", "Step"),
                rows, new int[] {9, 10, 16, 40, 110, 8});
        return wb.bytes();
    }

    /** The volume of {@code n} units in cubic metres, to three decimals. */
    private static Object volume(Object l, Object w, Object h, long n) {
        Number product = Values.mul(Values.mul(Values.mul(l, w), h), n);
        return Py.round(Values.dbl(product) / 1e6, 3);
    }

    /** The note of a check, or how many problems it found. */
    static Object checkNote(Map<String, Object> c) {
        if (Py.truthy(c.get("note"))) {
            return c.get("note");
        }
        return Py.truthy(at(c, "problems")) ? str(at(c, "problems")) + " problem(s)" : "";
    }

    // ---------------------------------------------------------------------------------- PDF
    /**
     * The bytes of a picture given as a data URL, or null when there is none or it cannot be
     * decoded. Characters outside the base 64 alphabet are skipped; the data ends at its padding.
     */
    static byte[] imageBytes(Object dataUrl) {
        if (!Py.truthy(dataUrl)) {
            return null;
        }
        String url = (String) dataUrl;
        int comma = url.indexOf(',');
        if (comma < 0) {
            return null;
        }
        String data = url.substring(comma + 1);
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length() * 3 / 4);
        int quad = 0;
        int left = 0;
        int pads = 0;
        for (int i = 0; i < data.length(); i++) {
            char c = data.charAt(i);
            if (c > 127) {
                return null;
            }
            if (c == '=') {
                if (quad >= 2 && quad + ++pads >= 4) {
                    return out.toByteArray();
                }
                continue;
            }
            int v = c >= 'A' && c <= 'Z' ? c - 'A' : c >= 'a' && c <= 'z' ? c - 'a' + 26 : c >= '0' && c <= '9' ? c - '0' + 52
                    : c == '+' ? 62 : c == '/' ? 63 : -1;
            if (v < 0) {
                continue;
            }
            pads = 0;
            switch (quad) {
                case 0 -> {
                    quad = 1;
                    left = v;
                }
                case 1 -> {
                    quad = 2;
                    out.write((left << 2) | (v >> 4));
                    left = v & 0x0f;
                }
                case 2 -> {
                    quad = 3;
                    out.write((left << 4) | (v >> 2));
                    left = v & 0x03;
                }
                default -> {
                    quad = 0;
                    out.write((left << 6) | v);
                    left = 0;
                }
            }
        }
        return quad != 0 ? null : out.toByteArray();
    }

    /**
     * The loading report as a PDF: landscape letter pages with the summary, the checks, the
     * loading steps of every selected plan and the freight that is on no truck.
     * {@code images} maps a plan id to the picture of its trailer (a data URL).
     */
    public static byte[] pdfBytes(Map<String, Object> project, Object planIds, Map<String, Object> units,
            Map<String, Object> images) {
        return ExportsPdf.report(project, planIds, units, images);
    }

    // -------------------------------------------------------------------------- print page
    private static String table(List<?> header, List<? extends List<?>> rows, String open) {
        StringBuilder b = new StringBuilder(open).append("<thead><tr>");
        for (Object h : header) {
            b.append("<th>").append(esc(str(h))).append("</th>");
        }
        b.append("</tr></thead><tbody>");
        for (List<?> r : rows) {
            b.append("<tr>");
            for (Object c : r) {
                b.append("<td>").append(esc(str(c != null ? c : ""))).append("</td>");
            }
            b.append("</tr>");
        }
        return b.append("</tbody></table>").toString();
    }

    /** The loading instructions as a page to print. */
    public static String printHtml(Map<String, Object> project, Object planIds, Map<String, Object> units,
            Map<String, Object> images) {
        Units u = new Units(units);
        List<Map<String, Object>> plans = selectedPlans(project, planIds);
        if (images == null || images.isEmpty()) {
            images = Map.of();
        }
        Object title = Py.or(project.get("name"), "Loading plan");
        StringBuilder parts = new StringBuilder();
        parts.append("<h1>").append(esc(title)).append("</h1>");
        parts.append("<p class='muted'>Loading instructions - printed ").append(stamp()).append(" from ").append(APPLICATION)
                .append(' ').append(VERSION).append(". ").append(esc(DISCLAIMER)).append("</p>");
        for (Map<String, Object> plan : plans) {
            Map<String, Object> s = mapAt(plan, "summary");
            Map<String, Object> truck = mapAt(plan, "truck");
            parts.append("<section><h2>Load ").append(str(at(plan, "load_number"))).append(": ").append(esc(at(truck, "name")))
                    .append("</h2>");
            if (!Py.truthy(at(plan, "valid"))) {
                parts.append("<p class='bad'>THIS PLAN FAILED VALIDATION. Do not load from it.</p>");
            }
            String weight = Py.eq(at(s, "weight_status"), "known") ? u.wtText(at(s, "loaded_weight_kg"))
                    : "not verified (some weights are not known)";
            parts.append("<p>").append(esc(u.dims(at(truck, "length_cm"), at(truck, "width_cm"), at(truck, "height_cm"))))
                    .append(" inside. Cube utilization ").append(pct(at(s, "cube_utilization"))).append(". ")
                    .append(grouped(at(s, "loaded_units"))).append(" of ").append(grouped(at(s, "total_units")))
                    .append(" units loaded. Loaded weight: ").append(esc(weight)).append(".</p>");
            Object src = at(plan, "id") instanceof String id ? images.get(id) : null;
            if (Py.truthy(src) && ((String) src).startsWith("data:image/")) {
                parts.append("<img src=\"").append(esc(src)).append("\" alt=\"Trailer view\">");
            }
            List<Map<String, Object>> warn = new ArrayList<>();
            for (Map<String, Object> w : mapsAt(plan, "warnings")) {
                if (!Py.eq(at(w, "severity"), "info")) {
                    warn.add(w);
                }
            }
            if (!warn.isEmpty()) {
                parts.append("<ul class='warn'>");
                for (Map<String, Object> w : warn.subList(0, Math.min(40, warn.size()))) {
                    parts.append("<li>").append(esc(at(w, "message"))).append("</li>");
                }
                parts.append("</ul>");
            }
            parts.append("<p class='muted'>Positions are measured from the front wall (cab end), from the left wall (left "
                    + "when standing at the doors, looking in) and from the floor.</p>");
            parts.append(table(STEP_HEADER, stepRows(plan, u), "<table class=\"steps\">"));
            parts.append("</section>");
        }
        List<List<Object>> left = unplacedRows(project, plans, u);
        if (!left.isEmpty()) {
            parts.append("<section><h2>Freight not loaded</h2>")
                    .append(table(List.of("SKU", "Description", "Remaining quantity", "Dimensions", "Weight", "Reason"), left,
                            "<table class=\"\">"))
                    .append("</section>");
        }
        String css = "\n"
                + "    @page { size: landscape; margin: 12mm; }\n"
                + "    body { font: 10pt/1.35 'Segoe UI', Arial, sans-serif; color: #16181c; }\n"
                + "    h1 { font-size: 18pt; margin: 0 0 4pt; } h2 { font-size: 13pt; margin: 14pt 0 4pt; }\n"
                + "    section { page-break-before: always; } section:first-of-type { page-break-before: auto; }\n"
                + "    .muted { color: #5a6069; font-size: 8.5pt; } .bad { color: #b3261e; font-weight: 700; }\n"
                + "    .warn { color: #7a4f00; font-size: 9pt; }\n"
                + "    img { max-width: 100%; max-height: 95mm; display: block; margin: 6pt 0; }\n"
                + "    table { border-collapse: collapse; width: 100%; font-size: 8.5pt; }\n"
                + "    th { background: #1c64d0; color: #fff; text-align: left; -webkit-print-color-adjust: exact; "
                + "print-color-adjust: exact; }\n"
                + "    th, td { border: 0.5pt solid #c9cdd3; padding: 2pt 4pt; vertical-align: top; }\n"
                + "    thead { display: table-header-group; } tr { page-break-inside: avoid; }\n"
                + "    ";
        return "<!doctype html><html><head><meta charset='utf-8'><title>" + esc(title) + "</title><style>" + css
                + "</style></head><body>" + parts + "</body></html>";
    }

    static Object reason(Map<String, Object> row) {
        Object reason = row.get("reason");
        if (reason instanceof String s && Planner.UNPLACED_REASONS.containsKey(s)) {
            return Planner.UNPLACED_REASONS.get(s);
        }
        return Py.or(row.get("reason_text"), "Not loaded");
    }

    // ------------------------------------------------------- pallets, consolidation, pallet loading
    static String kindText(Map<String, Object> x) {
        if (!Py.eq(at(x, "kind"), "loaded") && Py.truthy(x.get("loose"))) {
            return "Loose freight, on no pallet";
        }
        if (!Py.eq(at(x, "kind"), "loaded") && Py.truthy(x.get("consolidation"))) {
            return "Consolidated pallet (transfers not confirmed)";
        }
        return strict(KIND, at(x, "kind"));
    }

    private static String strict(Map<String, String> table, Object k) {
        if (!(k instanceof String) || !table.containsKey(k)) {
            throw new NoSuchElementException(Values.repr(k));
        }
        return table.get(k);
    }

    private static final Comparator<String> BY_CODE_POINT = (a, b) -> {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            int x = a.codePointAt(i);
            int y = b.codePointAt(j);
            if (x != y) {
                return Integer.compare(x, y);
            }
            i += Character.charCount(x);
            j += Character.charCount(y);
        }
        return Integer.compare(a.length() - i, b.length() - j);
    };

    /** The labels of the pallets a pallet was consolidated from, sorted, each once. */
    private static String origin(Map<String, Object> p) {
        TreeSet<String> labels = new TreeSet<>(BY_CODE_POINT);
        if (Py.truthy(p.get("origin"))) {
            for (Object o : each(p.get("origin"))) {
                if (o instanceof String s) {
                    labels.add(s);
                } else {
                    Map<String, Object> m = Py.map(o);
                    labels.add(str(m.containsKey("label") ? m.get("label") : ""));
                }
            }
        }
        return String.join(", ", labels);
    }

    private static Object dimsSource(Object source, Object otherwise) {
        return source instanceof String s && DIMS.containsKey(s) ? DIMS.get(s) : otherwise;
    }

    static Table palletRows(Map<String, Object> project, Units u) {
        List<String> header = List.of("Pallet label", "Barcode", "Packing status", "Loading status", "Source", "Boxes",
                "SKUs", "Mixed", "Length (" + u.length + ")", "Width (" + u.length + ")", "Loaded height (" + u.length + ")",
                "Size is", "Known box weight (" + u.weight + ")", "Tare (" + u.weight + ")", "Gross weight (" + u.weight + ")",
                "Weight is", "Stackable", "Carries on top (" + u.weight + ")", "Top load is", "Destination", "Orders",
                "Original pallets", "Exception", "Note");
        List<List<Object>> rows = new ArrayList<>();
        List<Map<String, Object>> pallets = mapsAt(project, "pallets");
        List<Map<String, Object>> views = Warehouse.views(project);
        StackCapacity capacity = stackCapacity;
        for (int i = 0; i < Math.min(pallets.size(), views.size()); i++) {
            Map<String, Object> p = pallets.get(i);
            Map<String, Object> v = views.get(i);
            if (capacity == null) {
                throw new IllegalStateException("Exports.wire has not been called: the pallet workbook cannot be written.");
            }
            Map<String, Object> cap = capacity.of(project, p, v);
            Object status = at(v, "weight_status");
            Object weightIs = Py.eq(status, "known") ? "known" : Py.eq(status, "partial") ? "NOT complete"
                    : Py.eq(status, "unknown") ? "not known" : status;
            Object exception = Py.truthy(at(v, "exception")) ? mapAt(v, "exception").get("reason") : null;
            rows.add(Py.listOf(at(v, "label"), at(v, "barcode"), strict(Warehouse.PACKING_LABELS, at(v, "packing_status")),
                    strict(Warehouse.LOADING_LABELS, at(v, "loading_status")),
                    Py.truthy(at(v, "simulated")) ? "simulated (not real picking)" : at(v, "source"), at(v, "boxes"),
                    at(v, "skus"), Py.truthy(at(v, "mixed")) ? "yes" : "no", u.len(at(v, "length_cm")), u.len(at(v, "width_cm")),
                    u.len(at(v, "height_cm")), dimsSource(at(v, "dims_source"), at(v, "dims_source")),
                    u.wt(at(v, "known_weight_kg")), u.wt(at(v, "tare_kg")), u.wt(at(v, "gross_kg")), weightIs,
                    Py.eq(at(cap, "status"), "no") ? "no" : "yes", u.wt(at(cap, "kg")), at(cap, "status"), at(v, "destination"),
                    join(", ", at(v, "orders")), origin(p),
                    exception instanceof String s && Warehouse.EXCEPTIONS.containsKey(s) ? Warehouse.EXCEPTIONS.get(s) : "",
                    at(v, "note")));
        }
        return new Table(header, rows);
    }

    static List<List<Object>> loadRows(Map<String, Object> record, Units u) {
        List<Map<String, Object>> placed = new ArrayList<>();
        for (Map<String, Object> x : mapsAt(record, "units")) {
            if (Py.truthy(at(x, "placed"))) {
                placed.add(x);
            }
        }
        placed.sort((a, b) -> Values.lt(at(a, "step"), at(b, "step")) ? -1 : Values.lt(at(b, "step"), at(a, "step")) ? 1 : 0);
        List<List<Object>> rows = new ArrayList<>();
        for (Map<String, Object> x : placed) {
            Object pos = at(x, "position");
            String where = u.lenText(at(x, "x")) + " from the front wall, " + u.lenText(at(x, "y")) + " from the left wall, "
                    + (Py.truthy(at(x, "on")) ? "ON TOP OF " + str(at(x, "on")) : "on the floor");
            Object st = at(x, "stack");
            String stack = Py.eq(st, "verified") ? "verified" : Py.eq(st, "forecast") ? "forecast"
                    : Py.eq(st, "unverified") ? "UNVERIFIED" : "";
            Object text = "";
            if (pos instanceof Map<?, ?> m) {
                text = m.containsKey("text") ? m.get("text") : "";
            }
            rows.add(Py.listOf(at(x, "step"), at(x, "label"), kindText(x), Py.eq(at(x, "tier"), "upper") ? "Upper" : "Floor",
                    Py.or(at(x, "on"), ""), Py.or(at(x, "under"), ""), stack, where, u.dims(at(x, "l"), at(x, "w"), at(x, "h")),
                    Py.truthy(x.get("rotated")) ? "quarter turn" : "as built", u.wt(at(x, "gross_kg")), at(x, "destination"),
                    at(x, "boxes"), join(" ", at(x, "warnings")), text));
        }
        return rows;
    }

    /** The number of boxes a freight line asks for; nothing when it is not a positive number. */
    private static long quantity(Map<String, Object> line) {
        Object q = line.get("quantity");
        if (q instanceof Boolean b) {
            return b ? 1 : 0;
        }
        if (q instanceof Number n) {
            double d = Values.dbl(n);
            if (d == d && d > 0) {
                return Values.toInt(q).longValue();
            }
        }
        return 0;
    }

    /** The pallets, their contents, the freight status and the pallet loading plan as an Excel workbook. */
    public static byte[] palletsXlsxBytes(Map<String, Object> project, Map<String, Object> units) {
        Units u = new Units(units);
        ExportsXlsx wb = new ExportsXlsx();
        LoadResults results = loadResults;
        if (results == null) {
            throw new IllegalStateException("Exports.wire has not been called: the pallet workbook cannot be written.");
        }
        Map<String, Object> res = results.of(project);
        Map<String, Object> t = mapAt(res, "totals");
        Map<String, Object> c = mapAt(res, "consolidation");
        List<List<Object>> rows = new ArrayList<>();
        rows.add(Py.listOf("Project", Py.or(project.get("name"), "")));
        rows.add(Py.listOf("Report created", stamp()));
        rows.add(Py.listOf("Application", APPLICATION + " " + VERSION));
        rows.add(Py.listOf("Note", PALLET_DISCLAIMER));
        rows.add(Py.listOf());
        rows.add(Py.listOf("Boxes on the manifest", at(t, "boxes")));
        rows.add(Py.listOf("Boxes packed", at(t, "packed")));
        rows.add(Py.listOf("Boxes still in packing", at(t, "in_packing")));
        rows.add(Py.listOf("Boxes on pallets", at(t, "on_pallets")));
        rows.add(Py.listOf("Packed boxes on no pallet", at(t, "packed_not_on_pallet")));
        rows.add(Py.listOf("Pallets", at(t, "pallets")));
        rows.add(Py.listOf("Pallets packed", at(t, "pallets_packed")));
        rows.add(Py.listOf("Pallets in packing", at(t, "pallets_in_packing")));
        rows.add(Py.listOf("Pallets loaded (confirmed)", at(t, "pallets_loaded")));
        rows.add(Py.listOf("Pallets with an exception", at(t, "pallets_exception")));
        rows.add(Py.listOf("Simulated pallets (not real picking)", at(t, "simulated_pallets")));
        rows.add(Py.listOf());
        rows.add(Py.listOf("Consolidations proposed (not carried out)", at(c, "proposed_plans")));
        rows.add(Py.listOf("Pallets eliminated if carried out (proposed)", at(c, "proposed_eliminated")));
        rows.add(Py.listOf("Consolidations confirmed", at(c, "confirmed_plans")));
        rows.add(Py.listOf("Pallets eliminated (confirmed)", at(c, "confirmed_eliminated")));
        rows.add(Py.listOf());
        Object planValue = at(res, "plan");
        Map<String, Object> load = mapAt(project, "load");
        Object record = load.get("plan");
        if (Py.truthy(planValue)) {
            Map<String, Object> plan = Py.map(planValue);
            Map<String, Object> m = mapAt(plan, "metrics");
            rows.add(Py.listOf("Pallet loading plan", "version " + str(at(plan, "version")) + ", "
                    + (Py.eq(at(plan, "mode"), "by_truck") ? "Plan by Truck" : "Plan by Packed Status")
                    + (Py.truthy(at(plan, "reserve")) ? " with space reserved for incoming freight" : "")));
            rows.add(Py.listOf("Result", at(plan, "statement")));
            rows.add(Py.listOf("Passed the independent checks", Py.truthy(at(plan, "valid")) ? "yes" : "NO"));
            rows.add(Py.listOf("Pallets with a position", str(at(m, "placed_pallets")) + " of " + str(at(m, "planned_pallets"))));
            rows.add(Py.listOf("Confirmed loaded now", at(m, "confirmed_loaded_now")));
            rows.add(Py.listOf("Ready pallets still to load", at(m, "remaining_to_load_now")));
            rows.add(Py.listOf("Reserved positions (forecast)", at(m, "reserved_positions")));
            rows.add(Py.listOf("Double stacks", at(m, "stacks")));
            rows.add(Py.listOf("Unverified stacks", at(m, "unverified_stacks")));
            rows.add(Py.listOf("Floor positions", at(m, "floor_positions")));
            rows.add(Py.listOf("Floor utilization", pct(at(m, "floor_utilization"))));
            rows.add(Py.listOf("Pallet envelope cube: actual / loadable now / forecast final", cube(mapAt(m, "envelope_cube"))));
            rows.add(Py.listOf("Product cube (boxes only): actual / loadable now / forecast final",
                    cube(mapAt(m, "product_cube"))));
            rows.add(Py.listOf("Loaded weight", Py.eq(at(m, "weight_status"), "known") ? u.wtText(at(m, "loaded_weight_kg"))
                    : "not verified (some weights are not known)"));
            rows.add(Py.listOf("Trailer length left", u.lenText(at(m, "remaining_length_cm"))));
        } else {
            rows.add(Py.listOf("Pallet loading plan", "none approved"));
        }
        wb.sheet("Summary", List.of("Item", "Value"), rows, new int[] {58, 110});
        Table pallets = palletRows(project, u);
        wb.sheet("Pallets", pallets.header(), pallets.rows(), null);
        Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
        rows = new ArrayList<>();
        for (Map<String, Object> p : mapsAt(project, "pallets")) {
            for (Map<String, Object> x : mapsAt(p, "contents")) {
                Map<String, Object> line = lineById(byId, at(x, "line_id"));
                boolean sized = Py.truthy(at(line, "length_cm")) && Py.truthy(at(line, "width_cm"))
                        && Py.truthy(at(line, "height_cm"));
                rows.add(Py.listOf(at(p, "label"), at(line, "order_number"), line.containsKey("order_line") ? line.get("order_line") : "",
                        at(line, "sku"), at(line, "name"), at(x, "count"),
                        sized ? u.dims(at(line, "length_cm"), at(line, "width_cm"), at(line, "height_cm")) : "",
                        u.wt(at(line, "weight_kg")), at(line, "destination")));
            }
        }
        wb.sheet("Pallet contents", List.of("Pallet label", "Order number", "Order line", "SKU", "Description", "Boxes",
                "Box size (L x W x H)", "Box weight (" + u.weight + ")", "Destination"), rows,
                new int[] {16, 16, 10, 18, 34, 8, 26, 14, 22});
        Map<String, Long> on = Warehouse.onPallets(project);
        rows = new ArrayList<>();
        for (Map<String, Object> line : mapsAt(project, "lines")) {
            long q = quantity(line);
            Object packed = at(line, "qty_packed");
            Object id = at(line, "id");
            rows.add(Py.listOf(at(line, "order_number"), line.containsKey("order_line") ? line.get("order_line") : "", at(line, "sku"),
                    at(line, "name"), q, packed, Values.sub(q, packed),
                    id instanceof String s && on.containsKey(s) ? (Object) on.get(s) : (Object) 0L,
                    Values.ge(packed, q) ? "Packed" : "In Packing", at(line, "destination")));
        }
        wb.sheet("Freight status", List.of("Order number", "Order line", "SKU", "Description", "Quantity ordered",
                "Quantity packed", "Quantity remaining", "On pallets", "Packing status", "Destination"), rows, null);
        List<Map<String, Object>> assignments = Warehouse.unitAssignments(project);
        if (assignments.size() <= 200000) {
            rows = new ArrayList<>();
            for (Map<String, Object> a : assignments) {
                rows.add(Py.listOf(at(a, "unit_id"), at(a, "sku"), at(a, "order_number"), at(a, "pallet"),
                        strict(Warehouse.PACKING_LABELS, at(a, "packing_status"))));
            }
            wb.sheet("Box to pallet", List.of("Box id", "SKU", "Order number", "Pallet label", "Packing status"), rows,
                    new int[] {22, 18, 16, 16, 14});
        }
        if (Py.truthy(record)) {
            Map<String, Object> rec = Py.map(record);
            wb.sheet("Pallet loading sequence", LOAD_HEADER, loadRows(rec, u),
                    new int[] {7, 16, 22, 8, 14, 14, 12, 60, 26, 12, 12, 20, 8, 70, 50});
            List<List<Object>> left = new ArrayList<>();
            for (Map<String, Object> x : mapsAt(rec, "units")) {
                if (!Py.truthy(at(x, "placed"))) {
                    left.add(Py.listOf(at(x, "label"), kindText(x), Py.or(at(x, "reason_text"), "")));
                }
            }
            for (Map<String, Object> x : mapsAt(rec, "excluded")) {
                left.add(Py.listOf(at(x, "label"), "Not planned", at(x, "reason")));
            }
            wb.sheet("Pallets not loaded", List.of("Pallet label", "Status", "Reason"), left, new int[] {16, 24, 100});
            rows = new ArrayList<>();
            for (Map<String, Object> v : mapsAt(load, "versions")) {
                rows.add(Py.listOf(at(v, "n"), at(v, "at"), at(v, "reason"),
                        str(at(v, "placed_pallets")) + " of " + str(at(v, "planned_pallets")), at(v, "stacks"), at(v, "summary")));
            }
            wb.sheet("Plan versions", List.of("Version", "Approved at", "Reason", "Pallets placed", "Stacks", "Changes"), rows,
                    new int[] {9, 24, 40, 16, 8, 60});
        }
        rows = new ArrayList<>();
        for (Map<String, Object> plan : mapsAt(project, "consolidations")) {
            for (Map<String, Object> tr : mapsAt(plan, "transfers")) {
                boolean stack = Py.eq(tr.get("kind"), "stack");
                rows.add(Py.listOf(at(plan, "id"), at(plan, "status"), at(tr, "from"), at(tr, "to"),
                        stack ? "whole pallet" : at(tr, "sku"),
                        stack ? "Set on top and band together; no box is moved" : at(tr, "name"), at(tr, "count"),
                        Py.truthy(at(tr, "done")) ? "done" : ""));
            }
        }
        wb.sheet("Consolidation transfers", List.of("Plan", "Plan status", "From pallet", "To pallet", "SKU", "Description",
                "Boxes", "Transferred"), rows, new int[] {16, 12, 14, 14, 18, 34, 8, 12});
        rows = new ArrayList<>();
        for (Map<String, Object> ev : mapsAt(load, "events")) {
            rows.add(Py.listOf(ev.containsKey("at") ? ev.get("at") : "", ev.containsKey("text") ? ev.get("text") : ""));
        }
        wb.sheet("Activity", List.of("When", "Event"), rows, new int[] {24, 110});
        return wb.bytes();
    }

    private static String cube(Map<String, Object> cube) {
        return pct(at(cube, "actual")) + " / " + pct(at(cube, "loadable_now")) + " / " + pct(at(cube, "forecast_final"));
    }

    private static Map<String, Object> lineById(Map<String, Map<String, Object>> byId, Object id) {
        if (!(id instanceof String) || !byId.containsKey(id)) {
            throw new NoSuchElementException(Values.repr(id));
        }
        return byId.get(id);
    }

    // ------------------------------------------------------------------------------ barcodes
    /** Bars and spaces of every Code 39 character: b narrow bar, B wide bar, s narrow space, S wide space. */
    static final Map<Character, String> CODE39 = code39();

    private static Map<Character, String> code39() {
        String[] table = {"0", "bsbSBsBsb", "1", "BsbSbsbsB", "2", "bsBSbsbsB", "3", "BsBSbsbsb", "4", "bsbSBsbsB",
            "5", "BsbSBsbsb", "6", "bsBSBsbsb", "7", "bsbSbsBsB", "8", "BsbSbsBsb", "9", "bsBSbsBsb", "A", "BsbsbSbsB",
            "B", "bsBsbSbsB", "C", "BsBsbSbsb", "D", "bsbsBSbsB", "E", "BsbsBSbsb", "F", "bsBsBSbsb", "G", "bsbsbSBsB",
            "H", "BsbsbSBsb", "I", "bsBsbSBsb", "J", "bsbsBSBsb", "K", "BsbsbsbSB", "L", "bsBsbsbSB", "M", "BsBsbsbSb",
            "N", "bsbsBsbSB", "O", "BsbsBsbSb", "P", "bsBsBsbSb", "Q", "bsbsbsBSB", "R", "BsbsbsBSb", "S", "bsBsbsBSb",
            "T", "bsbsBsBSb", "U", "BSbsbsbsB", "V", "bSBsbsbsB", "W", "BSBsbsbsb", "X", "bSbsBsbsB", "Y", "BSbsBsbsb",
            "Z", "bSBsBsbsb", "-", "bSbsbsBsB", ".", "BSbsbsBsb", " ", "bSBsbsBsb", "*", "bSbsBsBsb", "$", "bSbSbSbsb",
            "/", "bSbSbsbSb", "+", "bSbsbSbSb", "%", "bsbSbSbSb"};
        Map<Character, String> m = new LinkedHashMap<>();
        for (int i = 0; i < table.length; i += 2) {
            m.put(table[i].charAt(0), table[i + 1]);
        }
        return Collections.unmodifiableMap(m);
    }

    /** The text a barcode stands for: capitals, without the white space at its ends. */
    static String code39Value(Object text) {
        return Values.strip(str(Py.truthy(text) ? text : "")).toUpperCase(Locale.ROOT);
    }

    /**
     * The bars and spaces of a text as Code 39, with the start and stop character and no check
     * character, characters separated by a narrow gap ({@code i}); null when the text cannot be
     * written in Code 39 or is longer than 32 characters.
     */
    static String code39Bars(String value) {
        if (value.isEmpty() || value.codePointCount(0, value.length()) > 32) {
            return null;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '*' || !CODE39.containsKey(c)) {
                return null;
            }
        }
        String encoded = "*" + value + "*";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < encoded.length(); i++) {
            if (i > 0) {
                b.append('i');
            }
            b.append(CODE39.get(encoded.charAt(i)));
        }
        return b.toString();
    }

    /**
     * The text as a Code 39 barcode (inline SVG), so a label can be scanned in Loading Mode.
     * Code 39 has capitals, digits and {@code - . $ / + %} and space only: for any other text there
     * is no barcode, and the label is typed instead. Scanned labels are matched without regard
     * to case.
     */
    static String code39Svg(Object text) {
        String value = code39Value(text);
        String pattern = code39Bars(value);
        if (pattern == null) {
            return "";
        }
        double narrow = 1.0;
        double wide = 2.5;
        double x = 10.0;
        StringBuilder bars = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char ch = pattern.charAt(i);
            double w = ch == 'B' || ch == 'S' ? wide : narrow;
            if (ch == 'B' || ch == 'b') {
                bars.append("<rect x='").append(Py.fixed(x, 1)).append("' y='0' width='").append(Py.fixed(w, 1))
                        .append("' height='40'/>");
            }
            x += w;
        }
        double total = x + 10.0;
        return "<svg class='bars' viewBox='0 0 " + Py.fixed(total, 1) + " 40' width='" + Py.fixed(total * 0.33, 1)
                + "mm' height='14mm' preserveAspectRatio='none' role='img' aria-label='Barcode " + esc(value) + "'>" + bars
                + "</svg>";
    }

    /** The printable pallet labels of the whole project. */
    public static String palletsHtml(Map<String, Object> project, String what, Map<String, Object> units) {
        return palletsHtml(project, what, units, null, null);
    }

    /**
     * A printable page: {@code what} is "loading" (the pallet loading steps), "transfers" (the
     * transfer list of the consolidation {@code planId}) or anything else for the pallet labels
     * (of the pallets named in {@code labels}, or of all).
     */
    public static String palletsHtml(Map<String, Object> project, String what, Map<String, Object> units, Object labels,
            Object planId) {
        Units u = new Units(units);
        Object name = Py.or(project.get("name"), "Load");
        String stamp = "printed " + stamp() + " from " + APPLICATION + " " + VERSION;
        StringBuilder parts = new StringBuilder();
        String page = "landscape";
        if ("loading".equals(what)) {
            Object rec = mapAt(project, "load").get("plan");
            if (!Py.truthy(rec)) {
                throw new IllegalArgumentException("There is no approved pallet loading plan to print.");
            }
            Map<String, Object> record = Py.map(rec);
            Map<String, Object> plan = mapAt(record, "plan");
            parts.append("<h1>").append(esc(name)).append(": pallet loading steps</h1><p class='muted'>Plan version ")
                    .append(str(record.get("version"))).append(", ").append(esc(at(mapAt(plan, "truck"), "name"))).append(". ")
                    .append(stamp).append(". ").append(esc(PALLET_DISCLAIMER)).append("</p>");
            if (!Py.truthy(at(plan, "valid"))) {
                parts.append("<p class='bad'>THIS PLAN FAILED VALIDATION. Do not load from it.</p>");
            }
            parts.append("<p>").append(esc(at(record, "statement"))).append("</p>");
            parts.append("<p class='muted'>Load in step order. Confirm each pallet by its label before and after loading. "
                    + "Positions are measured from the front wall (cab end) and from the left wall (left when standing "
                    + "at the doors, looking in). Do not load a pallet marked forecast: it is not ready.</p>");
            List<List<Object>> rows = new ArrayList<>();
            for (List<Object> r : loadRows(record, u)) {
                rows.add(r.subList(0, r.size() - 1));
            }
            parts.append(table(LOAD_HEADER.subList(0, LOAD_HEADER.size() - 1), rows, "<table>"));
        } else if ("transfers".equals(what)) {
            Map<String, Object> plan = null;
            for (Map<String, Object> c : mapsAt(project, "consolidations")) {
                if (Py.eq(at(c, "id"), planId)) {
                    plan = c;
                    break;
                }
            }
            if (plan == null) {
                throw new IllegalArgumentException("That consolidation plan is not in the project.");
            }
            Object status = at(plan, "status");
            Object state = Py.eq(status, "proposed") ? "PROPOSED, not approved"
                    : Py.eq(status, "approved") ? "approved, transfers not confirmed"
                    : Py.eq(status, "confirmed") ? "carried out and confirmed" : Py.eq(status, "rejected") ? "rejected" : status;
            parts.append("<h1>").append(esc(name)).append(": consolidation transfer list</h1><p class='muted'>Plan ")
                    .append(esc(at(plan, "id"))).append(" (").append(esc(state)).append("). ").append(stamp).append(". ")
                    .append(esc(PALLET_DISCLAIMER)).append("</p><p>").append(esc(at(plan, "statement"))).append("</p>");
            List<List<Object>> rows = new ArrayList<>();
            for (Map<String, Object> t : mapsAt(plan, "transfers")) {
                if (Py.eq(t.get("kind"), "stack")) {
                    rows.add(Py.listOf("[  ]", "Set the whole pallet on top and band the two together", at(t, "from"), at(t, "to"),
                            "", !Py.eq(t.get("status"), "verified") ? "UNVERIFIED stack" : "verified stack"));
                } else {
                    rows.add(Py.listOf("[  ]", "Transfer " + str(at(t, "count")) + " box" + (!Py.eq(at(t, "count"), 1L) ? "es" : ""),
                            at(t, "from"), at(t, "to"), at(t, "sku"), at(t, "name")));
                }
            }
            parts.append(table(List.of("Done", "Move", "From pallet", "To pallet", "SKU", "Description"), rows, "<table>"));
            rows = new ArrayList<>();
            for (Map<String, Object> r : mapsAt(plan, "result")) {
                List<Object> contents = new ArrayList<>();
                for (Map<String, Object> c : mapsAt(r, "contents")) {
                    contents.add(str(at(c, "count")) + " x " + str(at(c, "sku")));
                }
                List<Object> sources = new ArrayList<>();
                for (Map.Entry<String, Object> e : mapAt(r, "sources").entrySet()) {
                    sources.add(e.getKey() + " (" + str(e.getValue()) + ")");
                }
                rows.add(Py.listOf((String) at(r, "label") + (Py.truthy(at(r, "new")) ? " (new label)" : ""), at(r, "boxes_total"),
                        join(", ", contents), u.lenText(at(r, "height_cm")), u.wtText(at(r, "gross_kg")), join(", ", sources)));
            }
            parts.append("<h2>Resulting pallets</h2>").append(table(List.of("Pallet label", "Boxes", "Contents",
                    "Proposed height", "Gross weight", "Original pallets"), rows, "<table>"));
            if (Py.truthy(at(plan, "eliminated"))) {
                parts.append("<p>Pallets emptied: ").append(esc(join(", ", at(plan, "eliminated")))).append(".</p>");
            }
        } else {
            page = "portrait";
            Set<String> want = null;
            if (Py.truthy(labels)) {
                want = new HashSet<>();
                for (Object x : each(labels)) {
                    want.add(Warehouse.keyOf(x));
                }
            }
            Map<String, Map<String, Object>> byId = Warehouse.linesById(project);
            List<Map<String, Object>> pallets = mapsAt(project, "pallets");
            List<Map<String, Object>> views = Warehouse.views(project);
            for (int i = 0; i < Math.min(pallets.size(), views.size()); i++) {
                Map<String, Object> p = pallets.get(i);
                Map<String, Object> v = views.get(i);
                if ((want != null && !want.contains(Warehouse.keyOf(at(p, "label")))) || !Py.truthy(at(p, "contents"))) {
                    continue;
                }
                StringBuilder rows = new StringBuilder();
                for (Map<String, Object> c : mapsAt(p, "contents")) {
                    Map<String, Object> line = lineById(byId, at(c, "line_id"));
                    rows.append("<tr><td>").append(esc(at(line, "sku"))).append("</td><td>").append(esc(at(line, "name")))
                            .append("</td><td>").append(esc(at(line, "order_number"))).append("</td><td class='n'>")
                            .append(str(at(c, "count"))).append("</td></tr>");
                }
                String origin = origin(p);
                String size = Py.truthy(at(v, "height_cm"))
                        ? u.dims(at(v, "length_cm"), at(v, "width_cm"), at(v, "height_cm")) + " ("
                                + str(dimsSource(at(v, "dims_source"), "")) + ")"
                        : "size not known";
                parts.append("<div class='label'><div class='big'>").append(esc(at(p, "label"))).append("</div>")
                        .append(code39Svg(Py.or(at(p, "barcode"), at(p, "label"))))
                        .append(Py.truthy(at(p, "barcode")) ? "<div class='code'>" + esc(at(p, "barcode")) + "</div>" : "")
                        .append("<div class='row'><b>").append(esc(Py.or(at(v, "destination"), "Destination not given")))
                        .append("</b> &middot; ").append(strict(Warehouse.PACKING_LABELS, at(v, "packing_status")))
                        .append(" &middot; ").append(str(at(v, "boxes"))).append(" boxes")
                        .append(Py.truthy(at(v, "simulated")) ? " &middot; SIMULATED" : "").append("</div>")
                        .append("<div class='row'>").append(esc(size)).append(" &middot; gross ")
                        .append(esc(u.wtText(at(v, "gross_kg")))).append("</div>")
                        .append(!origin.isEmpty() ? "<div class='row'>Consolidated from: " + esc(origin) + "</div>" : "")
                        .append("<table><thead><tr><th>SKU</th><th>Description</th><th>Order</th><th>Boxes</th></tr></thead>"
                                + "<tbody>").append(rows).append("</tbody></table><div class='muted'>").append(stamp)
                        .append("</div></div>");
            }
            if (parts.length() == 0) {
                throw new IllegalArgumentException("There is no pallet with boxes to print a label for.");
            }
        }
        String css = "\n"
                + "    @page { size: " + page + "; margin: 12mm; }\n"
                + "    body { font: 10pt/1.35 'Segoe UI', Arial, sans-serif; color: #16181c; }\n"
                + "    h1 { font-size: 18pt; margin: 0 0 4pt; } h2 { font-size: 13pt; margin: 14pt 0 4pt; }\n"
                + "    .muted { color: #5a6069; font-size: 8.5pt; } .bad { color: #b3261e; font-weight: 700; }\n"
                + "    table { border-collapse: collapse; width: 100%; font-size: 8.5pt; }\n"
                + "    th { background: #1c64d0; color: #fff; text-align: left; -webkit-print-color-adjust: exact; "
                + "print-color-adjust: exact; }\n"
                + "    th, td { border: 0.5pt solid #c9cdd3; padding: 2pt 4pt; vertical-align: top; } td.n { text-align: right; }\n"
                + "    thead { display: table-header-group; } tr { page-break-inside: avoid; }\n"
                + "    .label { page-break-after: always; border: 1.5pt solid #16181c; padding: 10mm; }\n"
                + "    .label:last-child { page-break-after: auto; }\n"
                + "    .big { font-size: 54pt; font-weight: 800; line-height: 1.05; word-break: break-all; }\n"
                + "    .bars { display: block; margin: 2mm 0 1mm; fill: #000; }\n"
                + "    .code { font: 16pt Consolas, monospace; letter-spacing: 2pt; margin: 2mm 0; }\n"
                + "    .row { font-size: 13pt; margin: 2mm 0; }\n"
                + "    ";
        return "<!doctype html><html><head><meta charset='utf-8'><title>" + esc(name) + "</title><style>" + css
                + "</style></head>" + "<body>" + parts + "</body></html>";
    }
}
