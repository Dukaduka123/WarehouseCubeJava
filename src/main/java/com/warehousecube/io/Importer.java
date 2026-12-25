package com.warehousecube.io;

import com.warehousecube.core.Planner;
import com.warehousecube.core.Values;
import com.warehousecube.engine.CsvIo;
import com.warehousecube.util.Py;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Freight import from Excel (.xlsx, .xlsm, .xls) and CSV files.
 *
 * <p>Table reading, header matching and number parsing (the alias lists and the number parser
 * are the engine's own, from {@link CsvIo}), with the desktop application's extra columns,
 * legacy {@code .xls} support, cell corrections, and one strict rule:
 *
 * <p><b>a unit of measure is never guessed.</b> It is taken from a column header that names it
 * ("Length (in)", "weight_kg") or chosen by the user. Until then no size or weight is read.
 *
 * <p>Nothing is filled in either: a missing dimension is an error on that row, and a missing
 * weight stays unknown (it is never read as 0).
 */
public final class Importer {
    private Importer() {
    }

    public static final Map<String, Double> LENGTH_TO_CM = ordered("in", 2.54, "ft", 30.48, "cm", 1.0, "mm", 0.1,
            "m", 100.0);
    public static final Map<String, Double> WEIGHT_TO_KG = ordered("lb", 0.45359237, "kg", 1.0);
    public static final long MAX_ROWS = 20000;
    public static final long MAX_ROWS_SHOWN = 2000;
    public static final long MAX_ISSUES = 500;
    public static final long MAX_FILE_BYTES = 60L * 1024 * 1024;
    public static final long MAX_UNZIPPED = 300L * 1024 * 1024;

    @SuppressWarnings("unchecked")
    private static <V> Map<String, V> ordered(Object... kv) {
        Map<String, V> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], (V) kv[i + 1]);
        }
        return Collections.unmodifiableMap(m);
    }

    private static Map<String, Object> field(String key, String label, boolean required, String group) {
        return Collections.unmodifiableMap(Py.dict("key", key, "label", label, "required", required, "group", group));
    }

    public static final List<Map<String, Object>> FIELDS = List.of(
            field("sku", "SKU / item ID", false, "Identity"),
            field("name", "Product name", false, "Identity"),
            field("description", "Product description", false, "Identity"),
            field("quantity", "Quantity", false, "Size and weight"),
            field("length", "Length", true, "Size and weight"),
            field("width", "Width", true, "Size and weight"),
            field("height", "Height", true, "Size and weight"),
            field("size", "Size in one column (W 33 x D 24 x H 34.5 in)", false, "Size and weight"),
            field("weight", "Weight per unit", false, "Size and weight"),
            field("stackable", "Stackable (yes/no)", false, "Stacking"),
            field("max_load", "Maximum stacking weight (carried on top)", false, "Stacking"),
            field("max_stack", "Maximum stacking layers", false, "Stacking"),
            field("max_stack_height", "Maximum stacking height", false, "Stacking"),
            field("fragile", "Fragile (yes/no)", false, "Stacking"),
            field("floor_only", "Floor only (yes/no)", false, "Stacking"),
            field("upright", "Upright only (yes/no)", false, "Orientation"),
            field("rotation", "Allowed rotations (any / upright / fixed)", false, "Orientation"),
            field("freight_type", "Freight type", false, "Other"),
            field("category", "Product category", false, "Other"),
            field("destination", "Destination", false, "Other"),
            field("stop", "Delivery stop", false, "Other"),
            field("priority", "Priority", false, "Other"),
            field("order_number", "Order number", false, "Other"),
            field("handling", "Handling restrictions", false, "Other"),
            field("order_line", "Order line number", false, "Packing and pallets"),
            field("qty_packed", "Quantity packed", false, "Packing and pallets"),
            field("qty_remaining", "Quantity remaining (not packed yet)", false, "Packing and pallets"),
            field("packing_status", "Packing status (Packed / In Packing)", false, "Packing and pallets"),
            field("pallet_label", "Pallet label", false, "Packing and pallets"),
            field("pallet_barcode", "Pallet barcode", false, "Packing and pallets"),
            field("pallet_status", "Pallet status (complete / open)", false, "Packing and pallets"));
    public static final List<String> FIELD_KEYS;
    public static final List<String> LENGTH_FIELDS = List.of("length", "width", "height", "max_stack_height");
    public static final List<String> WEIGHT_FIELDS = List.of("weight", "max_load");

    static final Map<String, List<String>> ALIAS_TABLE;

    private static List<String> with(String engineKey, String... more) {
        List<String> out = new ArrayList<>(CsvIo.ALIASES.get(engineKey));
        out.addAll(Arrays.asList(more));
        return out;
    }

    static {
        List<String> keys = new ArrayList<>();
        for (Map<String, Object> f : FIELDS) {
            keys.add((String) f.get("key"));
        }
        FIELD_KEYS = Collections.unmodifiableList(keys);

        Map<String, List<String>> a = new LinkedHashMap<>();
        a.put("sku", with("item_id", "sku number", "sku no", "item code", "product code", "material", "article",
                "store sku", "item sku", "product sku", "sku #", "stock number"));
        a.put("name", with("name"));
        a.put("description", List.of("description", "desc", "product description", "item description", "details",
                "notes"));
        a.put("quantity", with("quantity", "quantity ordered", "qty ordered", "cases", "cartons", "no of units",
                "number of units", "unit count"));
        a.put("length", with("length", "long", "length each", "unit length"));
        a.put("width", with("width", "wide", "unit width", "breadth"));
        a.put("height", with("height", "high", "unit height", "tall"));
        a.put("size", List.of("size", "dimensions", "dimension", "dims", "measurements", "l x w x h", "lxwxh",
                "w x d x h", "wxdxh", "w x l x h", "size l x w x h", "size w x d x h", "dimensions l x w x h",
                "dimensions w x d x h", "product size", "item size", "package size"));
        a.put("weight", with("weight", "gross weight", "weight each", "wt", "unit wt"));
        a.put("stackable", with("stackable", "can stack", "stacking allowed", "stackable?"));
        a.put("max_load", with("max_load", "max stacking weight", "maximum stacking weight", "max weight on top",
                "max top weight", "stacking weight", "max top load"));
        a.put("max_stack", with("max_stack", "max stacking layers", "maximum stacking layers", "max layers", "layers",
                "stack layers", "max stack layers", "tiers", "max stack high"));
        a.put("max_stack_height", List.of("max stack height", "maximum stack height", "max stacking height limit",
                "stack height limit", "max height stacked"));
        a.put("fragile", with("fragile", "fragile?", "is fragile"));
        a.put("floor_only", List.of("floor only", "floor", "floor loaded", "floor load only", "bottom only",
                "no stacking on others", "must be on floor"));
        a.put("upright", List.of("upright", "upright only", "this side up", "keep upright", "do not tip",
                "do not lay down"));
        a.put("rotation", with("rotation", "allowed rotations", "allowed rotation", "rotations",
                "allowed orientations", "rotatable", "can rotate", "rotate"));
        a.put("freight_type", List.of("type", "freight type", "freight_type", "shape", "packaging", "package type",
                "unit type", "handling unit"));
        a.put("category", List.of("category", "product category", "class", "commodity", "product group",
                "product type", "family"));
        a.put("destination", with("destination", "city", "deliver to", "store", "customer"));
        a.put("stop", with("stop", "stop no", "route stop", "sequence"));
        a.put("priority", with("priority"));
        a.put("order_number", List.of("order", "order number", "order_number", "order no", "order #", "po",
                "po number", "po #", "sales order", "shipment", "shipment number"));
        a.put("handling", List.of("handling", "special handling", "handling instructions", "handling restrictions",
                "instructions", "remarks", "restrictions", "handling restriction"));
        a.put("order_line", List.of("order line", "order line number", "order line no", "order line #", "line",
                "line number", "line no", "line #", "line item", "po line", "so line"));
        a.put("qty_packed", List.of("quantity packed", "qty packed", "packed qty", "packed quantity", "boxes packed",
                "packed boxes", "quantity picked", "qty picked", "picked qty", "picked quantity", "packed units"));
        a.put("qty_remaining", List.of("quantity remaining", "qty remaining", "remaining qty", "remaining quantity",
                "remaining", "open qty", "open quantity", "qty open", "qty to pack", "to pack", "outstanding",
                "balance"));
        a.put("packing_status", List.of("packing status", "pack status", "packed status", "status", "order status",
                "line status", "packing state"));
        a.put("pallet_label", List.of("pallet", "pallet label", "pallet id", "pallet number", "pallet no", "pallet #",
                "pallet name", "plt", "plt id", "lpn", "license plate", "pallet lpn", "handling unit id", "hu id",
                "pallet tag"));
        a.put("pallet_barcode", List.of("pallet barcode", "barcode", "pallet sscc", "sscc", "pallet bar code"));
        a.put("pallet_status", List.of("pallet status", "pallet state", "pallet complete", "pallet completed",
                "pallet closed", "pallet packed", "pallet ready"));
        // "stack height" is ambiguous in the engine's alias list (layers); keep the layer meaning there
        List<String> layers = new ArrayList<>();
        for (String alias : a.get("max_stack")) {
            if (!a.get("max_stack_height").contains(alias)) {
                layers.add(alias);
            }
        }
        a.put("max_stack", layers);
        ALIAS_TABLE = Collections.unmodifiableMap(a);
    }

    static final Map<String, String> TYPE_WORDS = ordered(
            "carton", "carton", "box", "carton", "case", "carton", "standard", "carton", "cartons", "carton",
            "boxes", "carton",
            "pallet", "pallet", "skid", "pallet", "pallets", "pallet", "plt", "pallet",
            "crate", "crate", "crates", "crate",
            "long", "long", "pipe", "long", "tube", "long", "lumber", "long", "bundle", "long",
            "appliance", "appliance", "appliances", "appliance",
            "furniture", "furniture",
            "irregular", "irregular", "roll", "irregular", "odd", "irregular", "other", "irregular");
    static final Map<String, String> ROTATION_WORDS = ordered(
            "any", "any", "free", "any", "all", "any", "yes", "any", "y", "any", "true", "any", "all sides", "any",
            "any side up", "any", "6", "any",
            "upright", "upright", "this side up", "upright", "up", "upright", "no", "upright", "n", "upright",
            "false", "upright", "horizontal", "upright", "horizontal only", "upright", "spin", "upright",
            "turn on floor", "upright", "2", "upright",
            "fixed", "fixed", "none", "fixed", "do not turn", "fixed", "no rotation", "fixed", "locked", "fixed",
            "1", "fixed");
    static final Set<String> PACKED_WORDS = Set.of("packed", "complete", "completed", "done", "closed", "finished",
            "ready", "full", "fully packed", "yes", "y", "true", "1");
    static final Set<String> PACKING_WORDS = Set.of("in packing", "packing", "in progress", "open", "partial",
            "partially packed", "picking", "in picking", "not packed", "pending", "not started", "new", "no", "n",
            "false", "0", "in pack");
    static final Map<String, List<String>> LENGTH_WORDS = ordered(
            "in", List.of("in", "inch", "inches", "\""), "ft", List.of("ft", "feet", "foot", "'"),
            "cm", List.of("cm", "centimeter", "centimeters", "centimetre", "centimetres"),
            "mm", List.of("mm", "millimeter", "millimeters", "millimetre", "millimetres"),
            "m", List.of("m", "meter", "meters", "metre", "metres"));
    static final Map<String, List<String>> WEIGHT_WORDS = ordered(
            "lb", List.of("lb", "lbs", "pound", "pounds"),
            "kg", List.of("kg", "kgs", "kilogram", "kilograms", "kilo", "kilos"));

    static final Map<String, String> SIZE_LABELS = ordered("w", "width", "width", "width", "wide", "width",
            "d", "depth", "depth", "depth", "deep", "depth", "l", "length", "length", "length", "long", "length",
            "h", "height", "height", "height", "high", "height", "tall", "height");
    static final Map<String, String> SIZE_UNITS = ordered("in", "in", "in.", "in", "inch", "in", "inches", "in",
            "\"", "in", "ft", "ft", "ft.", "ft", "feet", "ft", "foot", "ft", "cm", "cm", "mm", "mm", "m", "m");

    private static final String WS = "[" + ImporterText.WS + "]";
    private static final Pattern NOTE = Pattern.compile("\\(([^)]*)\\)");
    private static final Pattern TIMES = Pattern.compile(WS + "*[xX\u00d7*]" + WS + "*|" + WS + "+[bB][yY]" + WS + "+");
    private static final Pattern SIZE_PART = Pattern.compile(
            "^([A-Za-z .]*?)" + WS + "*(-?\\p{Nd}+(?:[.,]\\p{Nd}+)?)" + WS + "*([^\\n]*)\\z");

    /**
     * Read a size written in one cell: {@code W 33 x D 24 x H 34.5 in}, {@code 48 x 40 x 50},
     * {@code L 4.63 x W 2.5 x H 2.5 in (est.)}.
     *
     * <p>Returns {@code {"dims": [length, width, height] | null, "unit": unit named in the cell | null,
     * "note": remark in the cell, "problem": why it is not a full size}}, the numbers in
     * the cell's own unit. With labels: the height is H, the longer of the other two is the
     * length; three labels without a height (W, D, L) lie flat with the depth as height.
     * Without labels the three numbers are length, width, height in the order written.
     * A size with fewer than three usable dimensions gives no dimensions: none is guessed.
     */
    public static Map<String, Object> parseSize(String text) {
        Map<String, Object> out = Py.dict("dims", null, "unit", null, "note", "", "problem", "");
        String raw = ImporterText.strip(text == null ? "" : text);
        if (raw.isEmpty()) {
            out.put("problem", "is missing");
            return out;
        }
        List<String> notes = new ArrayList<>();
        Matcher nm = NOTE.matcher(raw);
        while (nm.find()) {
            String n = ImporterText.strip(nm.group(1));
            if (!n.isEmpty()) {
                notes.add(n);
            }
        }
        String body = ImporterText.strip(NOTE.matcher(raw).replaceAll(" "));
        List<String> parts = new ArrayList<>();
        Matcher tm = TIMES.matcher(body);
        int from = 0;
        while (tm.find()) {
            parts.add(body.substring(from, tm.start()));
            from = tm.end();
        }
        parts.add(body.substring(from));
        Map<String, Double> found = new LinkedHashMap<>();
        List<Double> plain = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        for (String piece : parts) {
            String part = ImporterText.strip(piece);
            if (part.isEmpty()) {
                continue;
            }
            Matcher m = SIZE_PART.matcher(part);
            if (!m.find()) {
                unknown.add(part);
                continue;
            }
            String label = ImporterText.lower(ImporterText.strip(m.group(1), " ."));
            double number = Double.parseDouble(ImporterText.asciiDigits(m.group(2)).replace(",", "."));
            String rest = ImporterText.strip(m.group(3));
            if (!rest.isEmpty()) {
                List<String> words = ImporterText.words(rest);
                String word = ImporterText.lower(words.get(0));
                String unit = SIZE_UNITS.get(word);
                if (unit == null) {
                    unit = SIZE_UNITS.get(ImporterText.stripEnd(word, "."));
                }
                if (unit != null) {
                    Object named = out.get("unit");
                    if (named != null && !named.equals(unit)) {
                        out.put("problem", "names more than one unit");
                        return out;
                    }
                    out.put("unit", unit);
                    rest = String.join(" ", words.subList(1, words.size()));
                }
                if (!rest.isEmpty()) {
                    notes.add(rest);
                }
            }
            if (number <= 0) {
                unknown.add(part);
            } else if (label.isEmpty()) {
                plain.add(number);
            } else if (SIZE_LABELS.containsKey(label) && !found.containsKey(SIZE_LABELS.get(label))) {
                found.put(SIZE_LABELS.get(label), number);
            } else {
                unknown.add(part);
            }
        }
        out.put("note", String.join("; ", notes));
        if (found.size() >= 3 && plain.isEmpty()) {
            if (found.containsKey("height")) {
                List<Double> others = new ArrayList<>();
                for (Map.Entry<String, Double> e : found.entrySet()) {
                    if (!e.getKey().equals("height") && others.size() < 2) {
                        others.add(e.getValue());
                    }
                }
                double a = others.get(0);
                double b = others.get(1);
                out.put("dims", Py.listOf(b > a ? b : a, b < a ? b : a, found.get("height")));
            } else {
                out.put("dims", Py.listOf(found.get("length"), found.get("width"), found.get("depth")));
            }
        } else if (plain.size() == 3 && found.isEmpty() && unknown.isEmpty()) {
            out.put("dims", Py.listOf(plain.get(0), plain.get(1), plain.get(2)));
        } else {
            int have = found.size() + plain.size();
            String problem = have != 0 ? "has " + have + " of 3 dimensions" : "has no recognisable dimensions";
            if (!unknown.isEmpty()) {
                problem += " (not understood: " + ImporterText.head(String.join(", ", unknown), 60) + ")";
            }
            out.put("problem", problem);
        }
        return out;
    }

    /** The file itself could not be read. The message is for the user. */
    public static class ImportFailure extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        public ImportFailure(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------------------- reading files
    /**
     * One sheet as a table: the column names, the data rows (every row as long as the column
     * list) and the spreadsheet row number of each data row. A sheet that cannot be used has
     * {@code failure} instead, and the other three are null.
     */
    public static final class Table {
        public final List<String> columns;
        public final List<List<String>> rows;
        public final List<Long> numbers;
        public final ImportFailure failure;

        Table(List<String> columns, List<List<String>> rows, List<Long> numbers) {
            this.columns = columns;
            this.rows = rows;
            this.numbers = numbers;
            this.failure = null;
        }

        Table(ImportFailure failure) {
            this.columns = null;
            this.rows = null;
            this.numbers = null;
            this.failure = failure;
        }

        public boolean ok() {
            return failure == null;
        }
    }

    /**
     * Collects the rows of a sheet and makes the table. The first row that is not empty holds the
     * column names; empty rows are skipped without shifting numbers.
     */
    static final class TableBuilder {
        private final List<Long> numbers = new ArrayList<>();
        private final List<List<String>> cells = new ArrayList<>();
        private long count;

        void add(long number, List<String> row) {
            boolean any = false;
            for (String c : row) {
                if (!c.isEmpty()) {
                    any = true;
                    break;
                }
            }
            if (!any) {
                return;
            }
            count++;
            if (count <= MAX_ROWS + 2) {       // rows past the limit are only counted
                numbers.add(number);
                cells.add(row);
            }
        }

        Table table() {
            if (count == 0) {
                throw new ImportFailure("The sheet is empty.");
            }
            List<String> header = new ArrayList<>(cells.get(0));
            while (!header.isEmpty() && header.get(header.size() - 1).isEmpty()) {
                header.remove(header.size() - 1);
            }
            if (header.isEmpty()) {
                throw new ImportFailure("The first row must contain the column names.");
            }
            List<String> columns = new ArrayList<>();
            Map<String, Integer> seen = new HashMap<>();
            for (int i = 0; i < header.size(); i++) {
                String h = header.get(i);
                String label = !h.isEmpty() ? h : "Column " + (i + 1);
                int n = seen.merge(label, 1, Integer::sum);
                columns.add(n == 1 ? label : label + " (" + n + ")");
            }
            if (count - 1 > MAX_ROWS) {
                throw new ImportFailure("The sheet has more than " + Py.grouped(MAX_ROWS) + " rows. Split it into "
                        + "smaller files.");
            }
            List<List<String>> data = new ArrayList<>();
            List<Long> rowNumbers = new ArrayList<>();
            int width = columns.size();
            for (int i = 1; i < cells.size(); i++) {
                List<String> row = cells.get(i);
                List<String> fitted = new ArrayList<>(width);
                for (int c = 0; c < width; c++) {
                    fitted.add(c < row.size() ? row.get(c) : "");
                }
                data.add(fitted);
                rowNumbers.add(numbers.get(i));
            }
            return new Table(columns, data, rowNumbers);
        }

        /** The table, or the reason the sheet cannot be used. */
        Table finish() {
            try {
                return table();
            } catch (ImportFailure e) {
                return new Table(e);
            }
        }
    }

    private static Map<String, Table> readCsv(byte[] data) {
        String text = ImporterCsv.decode(data);
        if (text == null || text.indexOf('\0') >= 0) {
            throw new ImportFailure("The file is not readable text. Save it as CSV (UTF-8) or as .xlsx.");
        }
        if (ImporterText.isBlank(text)) {
            throw new ImportFailure("The file is empty.");
        }
        ImporterCsv.Dialect dialect = ImporterCsv.sniff(ImporterText.head(text, 8192), ",;\t|");
        if (dialect == null) {
            dialect = ImporterCsv.Dialect.EXCEL;
        }
        ImporterCsv.Reader reader = new ImporterCsv.Reader(text, dialect);
        TableBuilder builder = new TableBuilder();
        long n = 0;
        for (List<String> row = reader.nextRow(); row != null; row = reader.nextRow()) {
            n++;
            List<String> cells = new ArrayList<>(row.size());
            for (String c : row) {
                cells.add(ImporterText.strip(c));
            }
            builder.add(n, cells);
        }
        Map<String, Table> out = new LinkedHashMap<>();
        out.put("", builder.table());
        return out;
    }

    private static boolean endsWith(String name, String... endings) {
        for (String e : endings) {
            if (name.endsWith(e)) {
                return true;
            }
        }
        return false;
    }

    /** {sheet name: table, or why the sheet cannot be used}. CSV has one sheet named "". */
    public static Map<String, Table> readFile(String filename, byte[] data) {
        if (data.length > MAX_FILE_BYTES) {
            throw new ImportFailure("The file is larger than 60 MB.");
        }
        if (data.length == 0) {
            throw new ImportFailure("The file is empty.");
        }
        String name = ImporterText.lower(filename == null ? "" : filename);
        boolean zip = data.length >= 2 && data[0] == 'P' && data[1] == 'K';
        if (endsWith(name, ".xlsx", ".xlsm") || (zip && !name.endsWith(".csv"))) {
            return ImporterXlsx.read(data);
        }
        if (name.endsWith(".xls") || ImporterXls.isCompoundDocument(data)) {
            return ImporterXls.read(data);
        }
        if (endsWith(name, ".csv", ".txt", ".tsv") || name.isEmpty()) {
            return readCsv(data);
        }
        throw new ImportFailure("Unsupported file type. Use an Excel workbook (.xlsx, .xls) or a CSV file.");
    }

    // ------------------------------------------------------------------- headers and units
    private static final Pattern SEPARATORS = Pattern.compile("[_\\-/]+");
    private static final Pattern BRACKETED = Pattern.compile("\\([^\\n]*?\\)|\\[[^\\n]*?\\]");
    private static final Pattern UNIT_WORD = Pattern.compile("(?<![" + ImporterText.WORD + "])"
            + "(?:cm|mm|in|inch|inches|ft|feet|kg|kgs|lb|lbs|pounds|m)(?![" + ImporterText.WORD + "])");
    private static final Pattern PUNCTUATION = Pattern.compile("[()\\[\\].,:]");

    static String norm(String header) {
        String h = ImporterText.lower(ImporterText.strip(header == null ? "" : header));
        return ImporterText.collapse(SEPARATORS.matcher(h).replaceAll(" "));
    }

    static String stripUnit(String header) {
        String h = BRACKETED.matcher(header).replaceAll(" ");
        h = UNIT_WORD.matcher(h).replaceAll(" ");
        return ImporterText.strip(ImporterText.collapse(h), " .:#");
    }

    /** Match columns to fields by name. Each column is used once; exact names win. */
    public static Map<String, String> suggestMapping(List<String> columns) {
        Map<String, String> normalized = new LinkedHashMap<>();
        for (String c : columns) {
            normalized.put(c, norm(c));
        }
        Map<String, String> stripped = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : normalized.entrySet()) {
            stripped.put(e.getKey(), stripUnit(e.getValue()));
        }
        Map<String, String> mapping = new LinkedHashMap<>();
        for (String k : FIELD_KEYS) {
            mapping.put(k, null);
        }
        Set<String> used = new HashSet<>();
        for (boolean exact : new boolean[] {true, false}) {
            for (String key : FIELD_KEYS) {
                if (Py.truthy(mapping.get(key))) {
                    continue;
                }
                List<String> aliases = new ArrayList<>(ALIAS_TABLE.getOrDefault(key, List.of()));
                aliases.add(key.replace("_", " "));
                for (String col : columns) {
                    if (used.contains(col)) {
                        continue;
                    }
                    String name = exact ? normalized.get(col) : stripped.get(col);
                    if (aliases.contains(name)) {
                        mapping.put(key, col);
                        used.add(col);
                        break;
                    }
                }
            }
        }
        return mapping;
    }

    /** The unit a column header names, e.g. 'Length (in)' or 'weight_kg'. Null if it names none. */
    public static String headerUnit(String column, Map<String, List<String>> words) {
        if (column == null || column.isEmpty()) {
            return null;
        }
        String n = " " + PUNCTUATION.matcher(norm(column)).replaceAll(" ") + " ";
        List<String> found = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : words.entrySet()) {
            for (String w : e.getValue()) {
                if (n.contains(" " + w + " ")) {
                    found.add(e.getKey());
                    break;
                }
            }
        }
        return found.size() == 1 ? found.get(0) : null;
    }

    // --------------------------------------------------------------------------- the import
    private static final Map<String, String> PROBLEM_FIELDS = ordered("length_cm", "length", "width_cm", "width",
            "height_cm", "height", "weight_kg", "weight", "max_load_kg", "max_load",
            "max_stack_height_cm", "max_stack_height", "delivery_stop", "stop");
    private static final List<String> SIZE_FIELDS = List.of("length", "width", "height");

    /** One uploaded file and the choices made for it so far. */
    public static final class Import {
        public final String token;
        public final String filename;
        public final Map<String, Table> sheets;
        public String sheet;
        /** The column of each field, per sheet. */
        public final Map<String, Map<String, String>> mapping = new LinkedHashMap<>();
        public String lengthUnit;
        public String weightUnit;
        /** Corrected cells: spreadsheet row number, then field, then the text to read instead. */
        public Map<Long, Map<String, String>> overrides = new LinkedHashMap<>();

        public Import(String filename, byte[] data) {
            this.token = "imp-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            this.filename = filename == null || filename.isEmpty() ? "freight" : filename;
            this.sheets = readFile(filename, data);
            String first = null;
            for (Map.Entry<String, Table> e : sheets.entrySet()) {
                if (e.getValue().ok()) {
                    first = e.getKey();
                    break;
                }
            }
            if (first == null) {
                throw sheets.values().iterator().next().failure;
            }
            // prefer the first sheet whose headers look like a freight list
            for (Map.Entry<String, Table> e : sheets.entrySet()) {
                if (e.getValue().ok()) {
                    Map<String, String> m = suggestMapping(e.getValue().columns);
                    if (Py.truthy(m.get("length")) && Py.truthy(m.get("width")) && Py.truthy(m.get("height"))) {
                        first = e.getKey();
                        break;
                    }
                }
            }
            this.sheet = first;
        }

        private Map<String, String> currentMapping(List<String> columns) {
            Map<String, String> suggested = suggestMapping(columns);
            Map<String, String> current = mapping.get(sheet);
            if (current == null) {
                mapping.put(sheet, suggested);
                current = suggested;
            }
            return current;
        }

        /**
         * Takes over the choices of a request: {@code sheet}, {@code mapping} ({field: column or
         * null}), {@code length_unit}, {@code weight_unit} and {@code overrides}
         * ({row number: {field: text}}); each only when it is given.
         */
        public void apply(Map<String, Object> opts) {
            Object wanted = opts.get("sheet");
            if (wanted != null && !wanted.equals(sheet)) {
                if (!(wanted instanceof String) || !sheets.containsKey(wanted)) {
                    throw new ImportFailure("The workbook has no sheet named '" + Py.str(wanted) + "'.");
                }
                Table t = sheets.get(wanted);
                if (!t.ok()) {
                    throw t.failure;
                }
                sheet = (String) wanted;
                overrides = new LinkedHashMap<>();
            }
            List<String> columns = sheets.get(sheet).columns;
            if (opts.get("mapping") != null) {
                Map<String, String> current = currentMapping(columns);
                for (Map.Entry<String, Object> e : Py.map(opts.get("mapping")).entrySet()) {
                    String key = e.getKey();
                    Object col = e.getValue();
                    if (!FIELD_KEYS.contains(key)) {
                        throw new ImportFailure("'" + key + "' is not a field that can be imported.");
                    }
                    if (Py.truthy(col) && !columns.contains(col)) {
                        throw new ImportFailure("The sheet has no column named '" + Py.str(col) + "'.");
                    }
                    current.put(key, Py.truthy(col) ? (String) col : null);
                }
            }
            if (opts.get("length_unit") != null) {
                Object unit = opts.get("length_unit");
                if (!LENGTH_TO_CM.containsKey(unit)) {
                    throw new ImportFailure("Unknown length unit '" + Py.str(unit) + "'.");
                }
                lengthUnit = (String) unit;
            }
            if (opts.get("weight_unit") != null) {
                Object unit = opts.get("weight_unit");
                if (!WEIGHT_TO_KG.containsKey(unit)) {
                    throw new ImportFailure("Unknown weight unit '" + Py.str(unit) + "'.");
                }
                weightUnit = (String) unit;
            }
            if (opts.get("overrides") != null) {
                overrides = new LinkedHashMap<>();
                for (Map.Entry<String, Object> e : Py.map(opts.get("overrides")).entrySet()) {
                    Long n = ImporterText.wholeNumber(String.valueOf(e.getKey()));
                    if (n == null) {
                        continue;
                    }
                    Map<String, String> cells = new LinkedHashMap<>();
                    if (e.getValue() instanceof Map<?, ?> given) {
                        for (Map.Entry<?, ?> c : given.entrySet()) {
                            if (FIELD_KEYS.contains(c.getKey())) {
                                cells.put((String) c.getKey(), c.getValue() == null ? "" : Py.str(c.getValue()));
                            }
                        }
                    }
                    overrides.put(n, cells);
                }
            }
        }

        // ------------------------------------------------------------------ reading the rows
        private static Map<String, Object> issue(Object row, String field, String severity, String message) {
            return Py.dict("row", row, "field", field, "severity", severity, "message", message);
        }

        /** One data row while it is read: its cells by field, and what is wrong with them. */
        private static final class Reading {
            final Map<String, String> mapping;
            final Map<String, String> raw;
            final List<Map<String, Object>> errors = new ArrayList<>();
            final List<Map<String, Object>> warnings = new ArrayList<>();

            Reading(Map<String, String> mapping, Map<String, String> raw) {
                this.mapping = mapping;
                this.raw = raw;
            }

            String text(String key) {
                String v = raw.get(key);
                return v == null ? "" : v;
            }

            void fail(String key, String message) {
                String value = ImporterText.head(text(key), 80);
                errors.add(Py.dict("field", key, "column", mapping.get(key), "value", value.isEmpty() ? null : value,
                        "message", message));
            }

            void warn(String field, String message) {
                warnings.add(Py.dict("field", field, "message", message));
            }

            Double number(String key, boolean required, boolean positive, Long minimum) {
                String text = text(key);
                if (text.isEmpty()) {
                    if (required) {
                        fail(key, "is missing");
                    }
                    return null;
                }
                double v;
                try {
                    v = CsvIo.parseNumber(text);
                } catch (NumberFormatException e) {
                    fail(key, "'" + ImporterText.head(text, 40) + "' is not a number");
                    return null;
                }
                if (positive && v <= 0) {
                    fail(key, "must be greater than 0");
                    return null;
                }
                if (minimum != null && v < minimum) {
                    fail(key, "cannot be less than " + Py.general((double) minimum));
                    return null;
                }
                return v;
            }

            /** A whole number ({@code Long}, or a big whole number when it does not fit), or null. */
            Number whole(String key, Long minimum) {
                Double v = number(key, false, false, minimum);
                if (v != null && v != Math.rint(v)) {
                    fail(key, "must be a whole number");
                    return null;
                }
                return v == null ? null : Values.whole(v);
            }

            boolean flag(String key, boolean otherwise) {
                String text = ImporterText.lower(text(key));
                if (text.isEmpty()) {
                    return otherwise;
                }
                if (CsvIo.TRUE_WORDS.contains(text)) {
                    return true;
                }
                if (CsvIo.FALSE_WORDS.contains(text)) {
                    return false;
                }
                fail(key, "'" + ImporterText.head(text, 40) + "' is not yes or no");
                return otherwise;
            }
        }

        private Map<String, String> rawOf(Map<String, String> mapping, Map<String, Integer> index, long rowNumber,
                List<String> row) {
            Map<String, String> fixed = overrides.getOrDefault(rowNumber, Map.of());
            Map<String, String> raw = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : mapping.entrySet()) {
                String col = e.getValue();
                if (col == null || col.isEmpty()) {
                    continue;
                }
                String key = e.getKey();
                raw.put(key, ImporterText.strip(fixed.containsKey(key) ? fixed.get(key) : row.get(index.get(col))));
            }
            return raw;
        }

        private static boolean mapped(Map<String, String> mapping, String key) {
            String col = mapping.get(key);
            return col != null && !col.isEmpty();
        }

        /**
         * Reads the chosen sheet with the choices made so far: the preview of the import. The
         * result also carries the valid freight lines ({@code _lines}), their row numbers
         * ({@code _valid_rows}) and whether rows are grouped by order line ({@code _grouped});
         * {@link Importer#publicResult} leaves those out.
         */
        public Map<String, Object> analyse() {
            Table table = sheets.get(sheet);
            List<String> columns = table.columns;
            List<List<String>> rows = table.rows;
            List<Long> numbers = table.numbers;
            Map<String, String> mapping = currentMapping(columns);
            Map<String, Integer> index = new HashMap<>();
            for (int i = 0; i < columns.size(); i++) {
                index.put(columns.get(i), i);
            }
            List<Map<String, Object>> issues = new ArrayList<>();

            // ---- units: from the user, else from the headers, else not chosen
            TreeSet<String> namedL = new TreeSet<>(com.warehousecube.util.Json::compareCodePoints);
            for (String k : LENGTH_FIELDS) {
                if (mapped(mapping, k)) {
                    String u = headerUnit(mapping.get(k), LENGTH_WORDS);
                    if (u != null) {
                        namedL.add(u);
                    }
                }
            }
            TreeSet<String> namedW = new TreeSet<>(com.warehousecube.util.Json::compareCodePoints);
            for (String k : WEIGHT_FIELDS) {
                if (mapped(mapping, k)) {
                    String u = headerUnit(mapping.get(k), WEIGHT_WORDS);
                    if (u != null) {
                        namedW.add(u);
                    }
                }
            }
            boolean userLength = lengthUnit != null && !lengthUnit.isEmpty();
            boolean userWeight = weightUnit != null && !weightUnit.isEmpty();
            String lengthUnitNow = lengthUnit;
            String lengthSource = userLength ? "user" : null;
            String weightUnitNow = weightUnit;
            String weightSource = userWeight ? "user" : null;
            if (namedL.size() > 1) {
                issues.add(issue(null, "length", !userLength ? "error" : "warning",
                        "The size columns name different units (" + String.join(", ", namedL) + "). All sizes of a "
                        + "file must be in one unit: convert the columns in the file, or choose the unit that is "
                        + "right for all of them."));
            } else if (namedL.size() == 1) {
                if (!userLength) {
                    lengthUnitNow = namedL.first();
                    lengthSource = "header";
                } else if (!lengthUnitNow.equals(namedL.first())) {
                    issues.add(issue(null, "length", "warning", "The column headers say the sizes are in "
                            + namedL.first() + ", but " + lengthUnitNow + " was chosen. Sizes are read as "
                            + lengthUnitNow + "."));
                }
            }
            if (namedW.size() > 1) {
                issues.add(issue(null, "weight", !userWeight ? "error" : "warning",
                        "The weight columns name different units (" + String.join(", ", namedW) + ")."));
            } else if (namedW.size() == 1) {
                if (!userWeight) {
                    weightUnitNow = namedW.first();
                    weightSource = "header";
                } else if (!weightUnitNow.equals(namedW.first())) {
                    issues.add(issue(null, "weight", "warning", "The column headers say the weights are in "
                            + namedW.first() + ", but " + weightUnitNow + " was chosen. Weights are read as "
                            + weightUnitNow + "."));
                }
            }

            List<Object> missingRequired = new ArrayList<>();
            for (String k : SIZE_FIELDS) {
                if (!mapped(mapping, k)) {
                    missingRequired.add(k);
                }
            }
            // one combined size column stands in for the three, when they are not all matched
            boolean useSize = mapped(mapping, "size") && !missingRequired.isEmpty();
            List<Map<String, Object>> sizes = new ArrayList<>();
            if (useSize) {
                missingRequired = new ArrayList<>();
                int col = index.get(mapping.get("size"));
                TreeSet<String> inCells = new TreeSet<>(com.warehousecube.util.Json::compareCodePoints);
                boolean without = false;
                for (int n = 0; n < rows.size(); n++) {
                    Map<String, String> fixed = overrides.getOrDefault(numbers.get(n), Map.of());
                    Map<String, Object> z = parseSize(fixed.containsKey("size") ? fixed.get("size") : rows.get(n).get(col));
                    sizes.add(z);
                    if (z.get("unit") != null) {
                        inCells.add((String) z.get("unit"));
                    }
                    if (z.get("dims") != null && z.get("unit") == null) {
                        without = true;
                    }
                }
                boolean noUnit = lengthUnitNow == null || lengthUnitNow.isEmpty();
                if (noUnit && inCells.size() == 1 && !without && !mapped(mapping, "max_stack_height")) {
                    lengthUnitNow = inCells.first();
                    lengthSource = "cells";
                } else if (noUnit && !inCells.isEmpty() && !without && inCells.size() > 1) {
                    lengthUnitNow = inCells.first();        // every cell names its own unit
                    lengthSource = "cells";
                }
            }
            List<Object> needs = new ArrayList<>();
            if (!missingRequired.isEmpty()) {
                needs.add("mapping");
                for (Object k : missingRequired) {
                    issues.add(issue(null, (String) k, "error", "No column is matched to " + k + ". Choose the column "
                            + "that holds it, or one column that holds the whole size."));
                }
            }
            if (lengthUnitNow == null || lengthUnitNow.isEmpty()) {
                needs.add("length_unit");
            }
            boolean weightMapped = mapped(mapping, "weight") || mapped(mapping, "max_load");
            if (weightMapped && (weightUnitNow == null || weightUnitNow.isEmpty())) {
                needs.add("weight_unit");
            }

            List<Map<String, Object>> outRows = new ArrayList<>();
            List<Map<String, Object>> lines = new ArrayList<>();
            if (!needs.isEmpty()) {
                for (int n = 0; n < rows.size() && n < MAX_ROWS_SHOWN; n++) {
                    outRows.add(Py.dict("row", numbers.get(n), "status", "pending", "values", null,
                            "raw", rawOf(mapping, index, numbers.get(n), rows.get(n)),
                            "errors", new ArrayList<>(), "warnings", new ArrayList<>()));
                }
                return result(columns, mapping, lengthUnitNow, weightUnitNow, lengthSource, weightSource, needs,
                        missingRequired, outRows, rows.size(), issues, new ArrayList<>(), new ArrayList<>());
            }

            double kLenFile = LENGTH_TO_CM.get(lengthUnitNow);
            Double kWt = weightUnitNow != null && !weightUnitNow.isEmpty() ? WEIGHT_TO_KG.get(weightUnitNow) : null;
            boolean grouped = mapped(mapping, "order_line");
            Map<List<Object>, Long> firstSeen = new HashMap<>();
            Map<String, Object[]> skuDims = new HashMap<>();
            List<Long> validRows = new ArrayList<>();
            for (int n = 0; n < rows.size(); n++) {
                long rowNo = numbers.get(n);
                Map<String, String> raw = rawOf(mapping, index, rowNo, rows.get(n));
                Reading r = new Reading(mapping, raw);

                double kLen = kLenFile;
                Double length = null;
                Double width = null;
                Double height = null;
                if (useSize) {
                    Map<String, Object> z = sizes.get(n);
                    if (z.get("dims") != null) {
                        List<Object> dims = Py.list(z.get("dims"));
                        length = (Double) dims.get(0);
                        width = (Double) dims.get(1);
                        height = (Double) dims.get(2);
                        if (z.get("unit") != null) {
                            kLen = LENGTH_TO_CM.get(z.get("unit"));      // the unit the cell itself names
                        }
                        String note = (String) z.get("note");
                        if (!note.isEmpty()) {
                            r.warn("size", "The size cell carries a remark: " + ImporterText.head(note, 160));
                        }
                    } else {
                        r.fail("size", (String) z.get("problem"));
                    }
                } else {
                    length = r.number("length", true, true, null);
                    width = r.number("width", true, true, null);
                    height = r.number("height", true, true, null);
                }
                Double weight = r.number("weight", false, false, 0L);
                Number quantity = mapped(mapping, "quantity") ? r.whole("quantity", 0L) : (Number) 1L;
                if (mapped(mapping, "quantity") && r.text("quantity").isEmpty()) {
                    r.fail("quantity", "is missing");
                }
                Double maxLoad = r.number("max_load", false, false, 0L);
                Double stackHeight = r.number("max_stack_height", false, true, null);

                String freightType = null;
                String typeText = ImporterText.lower(r.text("freight_type"));
                if (!typeText.isEmpty()) {
                    freightType = TYPE_WORDS.get(typeText);
                    if (freightType == null) {
                        r.fail("freight_type", "'" + ImporterText.head(typeText, 40) + "' is not a supported freight "
                                + "type (carton, pallet, crate, long, appliance, furniture, irregular)");
                    }
                }
                String rotation = null;
                String rotText = ImporterText.lower(r.text("rotation"));
                if (!rotText.isEmpty()) {
                    rotation = ROTATION_WORDS.get(rotText);
                    if (rotation == null) {
                        r.fail("rotation", "'" + ImporterText.head(rotText, 40) + "' is not a rotation rule (any, "
                                + "upright, fixed)");
                    }
                }
                if (mapped(mapping, "upright") && r.flag("upright", false)) {
                    if ("any".equals(rotation)) {
                        r.warn("rotation", "Marked upright only and 'any' rotation: it is kept upright.");
                    }
                    if (!"fixed".equals(rotation)) {
                        rotation = "upright";
                    }
                }

                String sku = ImporterText.head(r.text("sku"), 64);
                // ---- packing progress and the pallet this row's boxes stand on
                String palletLabel = ImporterText.head(ImporterText.strip(ImporterText.collapse(r.text("pallet_label"))), 64);
                String statusText = ImporterText.lower(ImporterText.strip(r.text("packing_status")));
                String packing = null;
                if (!statusText.isEmpty()) {
                    packing = PACKED_WORDS.contains(statusText) ? "packed"
                            : PACKING_WORDS.contains(statusText) ? "in_packing" : null;
                    if (packing == null) {
                        r.fail("packing_status", "'" + ImporterText.head(statusText, 40) + "' is not a packing status "
                                + "(Packed or In Packing)");
                    }
                }
                Boolean palletComplete = null;
                String palletText = ImporterText.lower(ImporterText.strip(r.text("pallet_status")));
                if (!palletText.isEmpty()) {
                    palletComplete = PACKED_WORDS.contains(palletText) ? Boolean.TRUE
                            : PACKING_WORDS.contains(palletText) ? Boolean.FALSE : null;
                    if (palletComplete == null) {
                        r.fail("pallet_status", "'" + ImporterText.head(palletText, 40) + "' is not a pallet status "
                                + "(complete or open)");
                    }
                }
                Number packed = r.whole("qty_packed", 0L);
                Number remaining = r.whole("qty_remaining", 0L);
                if (quantity != null) {
                    if (packed != null && Values.gt(packed, quantity)) {
                        r.fail("qty_packed", "is more than the quantity ordered (" + quantity + ")");
                        packed = null;
                    } else if (packed == null && remaining != null) {
                        if (Values.gt(remaining, quantity)) {
                            r.fail("qty_remaining", "is more than the quantity ordered (" + quantity + ")");
                        } else {
                            packed = Values.sub(quantity, remaining);
                        }
                    } else if (packed != null && remaining != null && !Values.eq(Values.add(packed, remaining), quantity)
                            && !grouped) {
                        r.warn("qty_remaining", "Packed (" + packed + ") and remaining (" + remaining + ") do not add "
                                + "up to the quantity (" + quantity + "). The packed quantity is used.");
                    }
                    if (packed == null) {
                        // no quantity given: the status decides; boxes listed on a pallet label are packed
                        packed = "packed".equals(packing) || (packing == null && !palletLabel.isEmpty()) ? quantity
                                : (Number) 0L;
                    } else if ("packed".equals(packing) && Values.lt(packed, quantity) && !grouped) {
                        r.warn("packing_status", "The status says Packed, but " + packed + " of " + quantity
                                + " are packed. The quantities are used: the rest is In Packing.");
                    }
                }
                Map<String, Object> values = new LinkedHashMap<>();
                String name = ImporterText.head(r.text("name"), 300);
                if (name.isEmpty()) {
                    name = ImporterText.head(r.text("description"), 300);
                }
                if (name.isEmpty()) {
                    name = sku;
                }
                if (name.isEmpty()) {
                    name = "Row " + rowNo;
                }
                values.put("sku", !sku.isEmpty() ? sku : "ROW-" + rowNo);
                values.put("name", name);
                values.put("description", ImporterText.head(r.text("description"), 2000));
                values.put("length_cm", length == null ? null : (Object) (length * kLen));
                values.put("width_cm", width == null ? null : (Object) (width * kLen));
                values.put("height_cm", height == null ? null : (Object) (height * kLen));
                // a weight that is missing, or entered as 0, is not known: it is never stored as 0
                values.put("weight_kg", weight != null && weight != 0 ? (Object) (weight * kWt) : null);
                values.put("quantity", quantity);
                values.put("stackable", r.flag("stackable", true));
                values.put("max_stack", r.whole("max_stack", 1L));
                values.put("max_load_kg", maxLoad == null ? null : (Object) (maxLoad * kWt));
                values.put("max_stack_height_cm", stackHeight == null ? null : (Object) (stackHeight * kLenFile));
                values.put("fragile", r.flag("fragile", false));
                values.put("floor_only", r.flag("floor_only", false));
                Number priority = r.whole("priority", null);
                values.put("priority", Py.truthy(priority) ? priority : (Object) 0L);
                values.put("destination", ImporterText.head(r.text("destination"), 120));
                values.put("delivery_stop", r.whole("stop", 1L));
                values.put("order_number", ImporterText.head(r.text("order_number"), 64));
                values.put("category", ImporterText.head(r.text("category"), 120));
                values.put("handling", ImporterText.head(r.text("handling"), 2000));
                values.put("source_row", rowNo);
                values.put("order_line", ImporterText.head(r.text("order_line"), 32));
                values.put("qty_packed", Py.truthy(packed) ? packed : (Object) 0L);
                if (sku.isEmpty()) {
                    r.warn("sku", "No SKU: it is imported as '" + values.get("sku") + "'.");
                }
                boolean hasDims = values.get("length_cm") != null && values.get("width_cm") != null
                        && values.get("height_cm") != null;
                if (hasDims) {
                    if (freightType == null) {
                        freightType = CsvIo.guessLong((Double) values.get("length_cm"), (Double) values.get("width_cm"),
                                (Double) values.get("height_cm")) ? "long" : "carton";
                    }
                }
                values.put("freight_type", freightType != null && !freightType.isEmpty() ? freightType : "carton");
                values.put("rotation", rotation != null && !rotation.isEmpty() ? rotation : "any");
                values.put("allowed_up", null);
                Map<String, Object> forLine = new LinkedHashMap<>(values);
                forLine.put("id", "row-" + rowNo);
                Map<String, Object> line = Planner.normalizeLine(forLine);
                line.put("pallet_label", palletLabel);
                line.put("pallet_barcode", ImporterText.head(ImporterText.strip(r.text("pallet_barcode")), 64));
                line.put("pallet_complete", palletComplete);
                if (r.errors.isEmpty()) {
                    for (Map<String, Object> p : Planner.lineProblems(line)) {
                        String field = (String) p.get("field");
                        String key = PROBLEM_FIELDS.getOrDefault(field, field);
                        if (useSize && SIZE_FIELDS.contains(key)) {
                            key = "size";
                        }
                        if ("error".equals(p.get("severity"))) {
                            r.fail(key, (String) p.get("message"));
                        } else if (key.equals("weight")) {
                            r.warn("weight", r.text("weight").isEmpty()
                                    ? "Weight is missing: this freight will be planned by size only, and no weight "
                                    + "limit can be verified for it."
                                    : "Weight is 0, which is read as not known: planned by size only.");
                        } else {
                            r.warn(key, (String) p.get("message"));
                        }
                    }
                }

                if (!sku.isEmpty()) {
                    List<Object> dup = new ArrayList<>(Planner.duplicateKey(line).toList());
                    dup.add(ImporterText.casefold(palletLabel));
                    dup.add(line.get("order_line"));
                    if (firstSeen.containsKey(dup)) {
                        r.warn("sku", "Duplicate record: same SKU, order and destination as row " + firstSeen.get(dup)
                                + ". Both are imported.");
                    } else {
                        firstSeen.put(dup, rowNo);
                    }
                    if (hasDims) {
                        double[] dims = {(Double) values.get("length_cm"), (Double) values.get("width_cm"),
                            (Double) values.get("height_cm")};
                        String key = ImporterText.lower(sku);
                        if (skuDims.containsKey(key)) {
                            double[] a = dims.clone();
                            double[] b = ((double[]) skuDims.get(key)[1]).clone();
                            Arrays.sort(a);
                            Arrays.sort(b);
                            boolean differs = false;
                            for (int i = 0; i < 3; i++) {
                                if (Math.abs(a[i] - b[i]) > 1e-6) {
                                    differs = true;
                                    break;
                                }
                            }
                            if (differs) {
                                r.warn("sku", "SKU " + sku + " has different dimensions in row " + skuDims.get(key)[0]
                                        + ".");
                            }
                        }
                        skuDims.putIfAbsent(key, new Object[] {rowNo, dims});
                    }
                }

                String status = !r.errors.isEmpty() ? "error" : !r.warnings.isEmpty() ? "warning" : "ok";
                for (Map<String, Object> e : r.errors) {
                    issues.add(issue(rowNo, (String) e.get("field"), "error", e.get("field") + " " + e.get("message")));
                }
                for (Map<String, Object> w : r.warnings) {
                    issues.add(issue(rowNo, (String) w.get("field"), "warning", (String) w.get("message")));
                }
                if (r.errors.isEmpty()) {
                    lines.add(line);
                    validRows.add(rowNo);
                }
                if (n < MAX_ROWS_SHOWN) {
                    Map<String, Object> shownValues = new LinkedHashMap<>(line);
                    shownValues.remove("id");
                    outRows.add(Py.dict("row", rowNo, "status", status, "values", shownValues, "raw", raw,
                            "errors", r.errors, "warnings", r.warnings));
                }
            }
            // ---- one order line on several pallets: the rows share the ordered quantity
            if (grouped) {
                Map<List<Object>, Number> ordered = new HashMap<>();
                for (Map<String, Object> line : lines) {
                    List<Object> key = groupKey(line);
                    if (key != null) {
                        Number so = ordered.getOrDefault(key, 0L);
                        Number q = (Number) line.get("quantity");
                        ordered.put(key, Values.gt(q, so) ? q : so);
                    }
                }
                Map<List<Object>, Number> packedSoFar = new HashMap<>();
                Map<Long, Map<String, Object>> shown = new HashMap<>();
                for (Map<String, Object> r : outRows) {
                    shown.put((Long) r.get("row"), r);
                }
                List<Map<String, Object>> kept = new ArrayList<>();
                List<Long> keptRows = new ArrayList<>();
                for (int i = 0; i < lines.size(); i++) {
                    Map<String, Object> line = lines.get(i);
                    long rowNo = validRows.get(i);
                    List<Object> key = groupKey(line);
                    if (key != null) {
                        Number would = Values.add(packedSoFar.getOrDefault(key, 0L), line.get("qty_packed"));
                        if (Values.gt(would, ordered.get(key))) {
                            String message = "Duplicate freight assignment: with this row, " + would + " boxes of order "
                                    + (Py.truthy(line.get("order_number")) ? line.get("order_number") : "(none)")
                                    + " line " + line.get("order_line") + " would be packed, but " + ordered.get(key)
                                    + " were ordered. Give the number of boxes on each pallet in a 'Quantity packed' "
                                    + "column.";
                            issues.add(issue(rowNo, "qty_packed", "error", message));
                            Map<String, Object> row = shown.get(rowNo);
                            if (row != null) {
                                row.put("status", "error");
                                Py.maps(row.get("errors")).add(Py.dict("field", "qty_packed",
                                        "column", mapping.get("qty_packed"), "value", Py.str(line.get("qty_packed")),
                                        "message", message));
                            }
                            continue;
                        }
                        packedSoFar.put(key, would);
                    }
                    kept.add(line);
                    keptRows.add(rowNo);
                }
                lines = kept;
                validRows = keptRows;
            }
            Map<String, Object> result = result(columns, mapping, lengthUnitNow, weightUnitNow, lengthSource,
                    weightSource, needs, missingRequired, outRows, rows.size(), issues, lines, validRows);
            result.put("_grouped", grouped);
            if (useSize) {
                List<Object> fields = new ArrayList<>();
                for (Map<String, Object> f : FIELDS) {
                    if (SIZE_FIELDS.contains(f.get("key"))) {
                        Map<String, Object> optional = new LinkedHashMap<>(f);
                        optional.put("required", false);
                        fields.add(optional);
                    } else {
                        fields.add(f);
                    }
                }
                result.put("fields", fields);
            }
            return result;
        }

        private Map<String, Object> result(List<String> columns, Map<String, String> mapping, String lengthUnitNow,
                String weightUnitNow, String lengthSource, String weightSource, List<Object> needs,
                List<Object> missingRequired, List<Map<String, Object>> outRows, long totalRows,
                List<Map<String, Object>> issues, List<Map<String, Object>> lines, List<Long> validRows) {
            Map<String, Object> summary = Planner.linesSummary(lines);
            Set<Object> invalidRows = new HashSet<>();
            Set<Object> attentionRows = new HashSet<>();
            for (Map<String, Object> i : issues) {
                if (i.get("row") != null) {
                    attentionRows.add(i.get("row"));
                    if ("error".equals(i.get("severity"))) {
                        invalidRows.add(i.get("row"));
                    }
                }
            }
            summary.put("records", totalRows);
            summary.put("valid", needs.isEmpty() ? (long) lines.size() : 0L);
            summary.put("invalid", (long) invalidRows.size());
            summary.put("attention", (long) attentionRows.size());
            List<Map<String, Object>> sorted = new ArrayList<>(issues);
            sorted.sort((a, b) -> {
                int sa = "error".equals(a.get("severity")) ? 0 : 1;
                int sb = "error".equals(b.get("severity")) ? 0 : 1;
                if (sa != sb) {
                    return Integer.compare(sa, sb);
                }
                long ra = a.get("row") == null ? 0 : (Long) a.get("row");
                long rb = b.get("row") == null ? 0 : (Long) b.get("row");
                return Long.compare(ra, rb);
            });
            List<Object> sheetNames = new ArrayList<>();
            Map<String, Object> unreadable = new LinkedHashMap<>();
            for (Map.Entry<String, Table> e : sheets.entrySet()) {
                if (!e.getKey().isEmpty()) {
                    sheetNames.add(e.getKey());
                }
                if (!e.getValue().ok()) {
                    unreadable.put(e.getKey(), e.getValue().failure.getMessage());
                }
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("token", token);
            out.put("filename", filename);
            out.put("sheets", sheetNames);
            out.put("sheet", sheet == null || sheet.isEmpty() ? null : sheet);
            out.put("unreadable_sheets", unreadable);
            out.put("columns", columns);
            out.put("mapping", mapping);
            out.put("fields", FIELDS);
            out.put("length_unit", lengthUnitNow);
            out.put("weight_unit", weightUnitNow);
            out.put("length_unit_source", lengthSource);
            out.put("weight_unit_source", weightSource);
            out.put("needs", needs);
            out.put("missing_required", missingRequired);
            out.put("summary", summary);
            out.put("rows", outRows);
            out.put("rows_truncated", totalRows > outRows.size());
            out.put("issues", sorted.size() > MAX_ISSUES ? new ArrayList<>(sorted.subList(0, (int) MAX_ISSUES)) : sorted);
            out.put("issues_truncated", sorted.size() > MAX_ISSUES);
            out.put("_lines", lines);
            out.put("_valid_rows", validRows);
            return out;
        }

        private static final Map<String, String> NEEDED = ordered(
                "mapping", "match the length, width and height columns",
                "length_unit", "choose the unit of the size columns",
                "weight_unit", "choose the unit of the weight columns");

        /**
         * Imports the file: the freight lines, the pallets the file names, remarks, and what was
         * imported from where. Refused while a choice is still open, and when rows are invalid
         * unless {@code skipInvalid} leaves them out.
         */
        public Map<String, Object> commit(boolean skipInvalid) {
            Map<String, Object> result = analyse();
            List<Object> needs = Py.list(result.get("needs"));
            if (!needs.isEmpty()) {
                List<String> what = new ArrayList<>();
                for (Object n : needs) {
                    what.add(NEEDED.get(n));
                }
                throw new ImportFailure("Before importing, " + String.join(" and ", what) + ".");
            }
            for (Map<String, Object> i : Py.maps(result.get("issues"))) {
                if ("error".equals(i.get("severity")) && i.get("row") == null) {
                    throw new ImportFailure((String) i.get("message"));
                }
            }
            long invalid = (Long) Py.map(result.get("summary")).get("invalid");
            if (invalid != 0 && !skipInvalid) {
                throw new ImportFailure(invalid + " row" + (invalid != 1 ? "s are" : " is") + " invalid. Correct them, "
                        + "or choose to import the valid rows only.");
            }
            List<Map<String, Object>> valid = Py.maps(result.get("_lines"));
            if (valid.isEmpty()) {
                throw new ImportFailure("The file has no valid freight rows.");
            }
            Assembled done = assemble(valid, Py.b(result.get("_grouped")));
            Set<Object> validRows = new HashSet<>(Py.list(result.get("_valid_rows")));
            List<Object> skipped = new ArrayList<>();
            for (Long n : sheets.get(sheet).numbers) {
                if (!validRows.contains(n)) {
                    skipped.add(n);
                }
            }
            String now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS)
                    .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")) + "+00:00";
            return Py.dict("ok", true, "lines", done.lines(), "pallets", done.pallets(), "notes", done.notes(),
                    "import_info", Py.dict("filename", filename, "sheet", sheet == null || sheet.isEmpty() ? null : sheet,
                            "imported_at", now, "length_unit", result.get("length_unit"),
                            "weight_unit", result.get("weight_unit"), "records", (long) done.lines().size()),
                    "skipped_rows", skipped,
                    "summary", Planner.linesSummary(done.lines()));
        }
    }

    /** Rows with the same order number, order line number and SKU are one order line. Null without an order line. */
    public static List<Object> groupKey(Map<String, Object> line) {
        if (!Py.truthy(line.get("order_line"))) {
            return null;
        }
        return Py.listOf(ImporterText.casefold((String) line.get("order_number")),
                ImporterText.casefold((String) line.get("order_line")), ImporterText.casefold((String) line.get("sku")));
    }

    /** What {@link #assemble} gives: the freight lines, the pallets and the remarks. */
    public record Assembled(List<Map<String, Object>> lines, List<Map<String, Object>> pallets, List<Object> notes) {
    }

    /**
     * Valid rows -> freight lines and the pallets the file names.
     *
     * <p>Every row becomes a freight line, except that rows of one order line (when the file has
     * an order line number column) become one line whose packed quantity is the sum of its
     * rows. A row with a pallet label puts its packed boxes on that pallet. Labels are compared
     * without regard to case; the first spelling is kept.
     */
    public static Assembled assemble(List<Map<String, Object>> rows, boolean grouped) {
        List<Map<String, Object>> lines = new ArrayList<>();
        Map<List<Object>, Map<String, Object>> byKey = new HashMap<>();
        Map<String, Map<String, Object>> pallets = new LinkedHashMap<>();
        Map<String, List<Boolean>> stated = new HashMap<>();
        Map<String, List<Map<String, Object>>> linesOn = new HashMap<>();
        List<String> notes = new ArrayList<>();
        Map<String, String> barcodes = new HashMap<>();
        for (Map<String, Object> row : rows) {
            String label = Py.truthy(row.get("pallet_label")) ? (String) row.get("pallet_label") : "";
            String barcode = Py.truthy(row.get("pallet_barcode")) ? (String) row.get("pallet_barcode") : "";
            Object complete = row.get("pallet_complete");
            List<Object> key = grouped ? groupKey(row) : null;
            Map<String, Object> line = key != null ? byKey.get(key) : null;
            if (line == null) {
                line = new LinkedHashMap<>();
                for (Map.Entry<String, Object> e : row.entrySet()) {
                    if (Planner.LINE_DEFAULTS.containsKey(e.getKey())) {
                        line.put(e.getKey(), e.getValue());
                    }
                }
                line.put("id", Planner.newLineId());
                lines.add(line);
                if (key != null) {
                    byKey.put(key, line);
                }
            } else {
                if (!Values.eq(row.get("quantity"), line.get("quantity"))) {
                    notes.add("Order " + (Py.truthy(row.get("order_number")) ? row.get("order_number") : "(none)")
                            + " line " + row.get("order_line") + ": the quantity ordered differs between rows ("
                            + Py.str(line.get("quantity")) + " and " + Py.str(row.get("quantity"))
                            + "). The larger is used.");
                    line.put("quantity", Values.gt(row.get("quantity"), line.get("quantity")) ? row.get("quantity")
                            : line.get("quantity"));
                }
                line.put("qty_packed", Values.add(line.get("qty_packed"), row.get("qty_packed")));
                if (line.get("weight_kg") == null) {
                    line.put("weight_kg", row.get("weight_kg"));
                }
            }
            if (!label.isEmpty()) {
                String k = ImporterText.casefold(label);
                Map<String, Object> pallet = pallets.get(k);
                if (pallet == null) {
                    pallet = Py.dict("label", label, "barcode", "", "source", "imported", "contents", new ArrayList<>());
                    pallets.put(k, pallet);
                    stated.put(k, new ArrayList<>());
                    linesOn.put(k, new ArrayList<>());
                } else if (!pallet.get("label").equals(label) && !barcodes.containsKey("spelling:" + k)) {
                    barcodes.put("spelling:" + k, label);
                    notes.add("Pallet label '" + label + "' and '" + pallet.get("label") + "' differ only in capitals "
                            + "or spaces: they are taken as one pallet.");
                }
                if (!barcode.isEmpty()) {
                    String owner = barcodes.get(ImporterText.casefold(barcode));
                    if (owner != null && !owner.isEmpty() && !owner.equals(k)) {
                        notes.add("Barcode " + barcode + " is given for two pallets (" + pallets.get(owner).get("label")
                                + " and " + label + "). It is kept for " + pallets.get(owner).get("label") + " only.");
                    } else if (((String) pallet.get("barcode")).isEmpty()) {
                        pallet.put("barcode", barcode);
                        barcodes.put(ImporterText.casefold(barcode), k);
                    }
                }
                if (Values.gt(row.get("qty_packed"), 0L)) {
                    Py.list(pallet.get("contents")).add(Py.dict("line_id", line.get("id"), "count", row.get("qty_packed")));
                } else {
                    notes.add("Row " + Py.str(row.get("source_row")) + ": pallet " + label + " is named, but no box of "
                            + "this row is packed yet, so nothing was put on the pallet for it.");
                }
                linesOn.get(k).add(line);
                if (complete != null) {
                    stated.get(k).add(Py.truthy(complete));
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        long inferred = 0;
        for (Map.Entry<String, Map<String, Object>> e : pallets.entrySet()) {
            Map<String, Object> pallet = e.getValue();
            List<Boolean> said = stated.get(e.getKey());
            List<Map<String, Object>> on = linesOn.get(e.getKey());
            boolean hasContents = !Py.list(pallet.get("contents")).isEmpty();
            boolean done;
            if (!said.isEmpty()) {
                if (new HashSet<>(said).size() > 1) {
                    notes.add("Pallet " + pallet.get("label") + " is called complete on some rows and open on others: "
                            + "it is taken as still In Packing.");
                }
                done = !said.contains(Boolean.FALSE);
            } else {
                done = hasContents;
                if (done) {
                    for (Map<String, Object> x : on) {
                        if (!Values.ge(x.get("qty_packed"), x.get("quantity"))) {
                            done = false;
                            break;
                        }
                    }
                }
                inferred += done ? 1 : 0;
            }
            pallet.put("packing_status", done && hasContents ? "packed" : "in_packing");
            out.add(pallet);
        }
        if (inferred != 0) {
            notes.add(inferred + " pallet" + (inferred != 1 ? "s were" : " was") + " taken as complete (Packed) because "
                    + "everything listed on " + (inferred != 1 ? "them" : "it") + " is packed. If a pallet is "
                    + "still being built, set it back to In Packing on the Pallets page.");
        }
        List<Object> unique = new ArrayList<>(new LinkedHashSet<>(notes));
        return new Assembled(lines, out, unique.size() > 60 ? new ArrayList<>(unique.subList(0, 60)) : unique);
    }

    /** A result of {@link Import#analyse} without its working entries (those whose name begins with "_"). */
    public static Map<String, Object> publicResult(Map<String, Object> result) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : result.entrySet()) {
            if (!e.getKey().startsWith("_")) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------------- templates
    public static final List<String> TEMPLATE_COLUMNS = List.of("SKU", "Product description", "Quantity", "Length",
            "Width", "Height", "Weight", "Stackable", "Max stacking weight", "Max stacking layers", "Upright only",
            "Allowed rotations", "Fragile", "Floor only", "Destination", "Delivery stop", "Priority", "Order number",
            "Product category", "Freight type", "Handling restrictions", "Order line", "Quantity packed",
            "Pallet label");
    private static final List<String> LEN_COLS = List.of("Length", "Width", "Height");
    private static final List<String> WT_COLS = List.of("Weight", "Max stacking weight");
    /** Invented example rows (not real products). Sizes in inches, weights in pounds. */
    public static final List<List<Object>> EXAMPLE_ROWS = List.of(
            Collections.unmodifiableList(Arrays.asList((Object) "PAL-4840", "Mixed goods on a 48 x 40 pallet", 12L, 48L,
                    40L, 50L, 950L, "yes", 1000L, 2L, "yes", "upright", "no", "no", "Chicago, IL", 2L, 1L, "SO-10021",
                    "Grocery", "pallet", "Keep upright", 1L, "", "")),
            Collections.unmodifiableList(Arrays.asList((Object) "BOX-M", "Medium carton", 60L, 24L, 16L, 16L, 28L, "yes",
                    "", "", "no", "any", "no", "no", "Chicago, IL", 2L, 0L, "SO-10021", "General", "carton", "", 2L, 40L,
                    "PLT-001")),
            Collections.unmodifiableList(Arrays.asList((Object) "TV-55", "55 inch television, boxed", 8L, 55L, 8L, 34L,
                    48L, "no", "", "", "yes", "upright", "yes", "no", "Columbus, OH", 1L, 2L, "SO-10034", "Electronics",
                    "carton", "Fragile. Do not lay flat.", 1L, 8L, "PLT-002")),
            Collections.unmodifiableList(Arrays.asList((Object) "DRUM-55", "55 gallon drum", 6L, 24L, 24L, 35L, 420L,
                    "no", "", "", "yes", "upright", "no", "yes", "Columbus, OH", 1L, 0L, "SO-10034", "Chemicals",
                    "irregular", "Floor only", 2L, "", "")));

    /** The header and the example rows of the import template. */
    public record TemplateTable(List<String> header, List<List<Object>> rows) {
    }

    public static TemplateTable templateTable(String units) {
        return templateTable(units, true);
    }

    /** Header and example rows of the import template, in imperial or metric units. */
    public static TemplateTable templateTable(String units, boolean examples) {
        boolean metric = "metric".equals(units);
        String lu = metric ? "cm" : "in";
        String wu = metric ? "kg" : "lb";
        List<String> header = new ArrayList<>();
        for (String c : TEMPLATE_COLUMNS) {
            header.add(LEN_COLS.contains(c) ? c + " (" + lu + ")" : WT_COLS.contains(c) ? c + " (" + wu + ")" : c);
        }
        List<List<Object>> rows = new ArrayList<>();
        if (examples) {
            for (List<Object> example : EXAMPLE_ROWS) {
                List<Object> r = new ArrayList<>(example);
                if (metric) {
                    for (int i = 0; i < TEMPLATE_COLUMNS.size(); i++) {
                        String c = TEMPLATE_COLUMNS.get(i);
                        if ("".equals(r.get(i))) {
                            continue;
                        }
                        if (LEN_COLS.contains(c)) {
                            r.set(i, Py.round(((Number) r.get(i)).doubleValue() * 2.54, 1));
                        } else if (WT_COLS.contains(c)) {
                            r.set(i, Py.round(((Number) r.get(i)).doubleValue() * 0.45359237, 1));
                        }
                    }
                }
                rows.add(r);
            }
        }
        return new TemplateTable(header, rows);
    }

    private static void csvRow(StringBuilder out, List<?> row) {
        boolean first = true;
        for (Object v : row) {
            if (!first) {
                out.append(',');
            }
            first = false;
            String s = v == null ? "" : Py.str(v);
            boolean quote = false;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == ',' || c == '"' || c == '\r' || c == '\n') {
                    quote = true;
                    break;
                }
            }
            if (quote) {
                out.append('"').append(s.replace("\"", "\"\"")).append('"');
            } else {
                out.append(s);
            }
        }
        if (row.size() == 1 && "".equals(row.get(0) == null ? "" : Py.str(row.get(0)))) {
            out.append("\"\"");
        }
        out.append("\r\n");
    }

    /** The import template as a CSV file: UTF-8 with a byte order mark, lines ending in CR LF. */
    public static byte[] templateCsv(String units) {
        TemplateTable t = templateTable(units);
        StringBuilder buf = new StringBuilder("\ufeff");
        csvRow(buf, t.header());
        for (List<Object> r : t.rows()) {
            csvRow(buf, r);
        }
        return buf.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] templateXlsx(String units) {
        return templateXlsx(units, true, null);
    }

    public static byte[] templateXlsx(String units, boolean examples) {
        return templateXlsx(units, examples, null);
    }

    /**
     * The import template as an Excel workbook: a "Freight" sheet with the header (and the
     * example rows, then {@code extraRows}) and a "Read me" sheet that explains the columns.
     */
    public static byte[] templateXlsx(String units, boolean examples, List<List<Object>> extraRows) {
        return ImporterTemplate.workbook(templateTable(units, examples), examples, extraRows);
    }
}
