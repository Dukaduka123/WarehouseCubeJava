package com.warehousecube.io;

import com.warehousecube.core.Planner;
import com.warehousecube.core.Presets;
import com.warehousecube.core.Values;
import com.warehousecube.core.Warehouse;
import com.warehousecube.engine.Engine;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * What the application keeps on this computer between sessions, and the project file format.
 *
 * <ul>
 * <li>{@code %APPDATA%\WarehouseCubeApp\prefs.json}: preferences and the recent-projects list</li>
 * <li>{@code %APPDATA%\WarehouseCubeApp\trucks.json}: truck configurations the user saved</li>
 * <li>{@code *.warehousecube}: a project: plain JSON, versioned, validated on opening</li>
 * </ul>
 *
 * <p>Nothing is stored anywhere else and nothing leaves the computer.
 */
public final class Storage {
    private Storage() {
    }

    public static final String PROJECT_FORMAT = "warehousecube-project";
    /** 2: packing status, pallets, consolidations, pallet loading plan. */
    public static final long PROJECT_VERSION = 2;
    public static final String PROJECT_EXTENSION = ".warehousecube";
    public static final long MAX_PROJECT_BYTES = 200L * 1024 * 1024;
    public static final int MAX_RECENT = 10;
    public static final List<String> LENGTH_UNITS = List.of("in", "ft", "cm", "mm", "m");
    public static final List<String> WEIGHT_UNITS = List.of("lb", "kg");
    /** The version of the application, written into every project file. */
    public static final String APP_VERSION = "1.1.1";

    /** The preferences that are kept, with their starting values. Take a copy with {@link #defaultPrefs()}. */
    public static final Map<String, Object> DEFAULT_PREFS = java.util.Collections.unmodifiableMap(defaultPrefs());

    /** A fresh copy of the starting preferences. */
    public static Map<String, Object> defaultPrefs() {
        return Py.dict("units", Py.dict("length", "in", "weight", "lb"), "theme", "light", "viewer", new LinkedHashMap<String, Object>());
    }

    /**
     * The presets the application offers (key and label, in the order they are shown), from the
     * reference data: typical inside dimensions. Real equipment differs, which is why every value
     * can be edited and a truck is "unverified" until someone says it was measured.
     */
    public static final List<List<String>> PRESET_ORDER = List.of(
            List.of("dry_van_53", "53 ft dry van"), List.of("dry_van_48", "48 ft dry van"), List.of("pup_28", "28 ft pup trailer"),
            List.of("straight_truck_26", "26 ft box truck"), List.of("reefer_53", "53 ft refrigerated trailer"),
            List.of("box_truck_16", "16 ft box truck"), List.of("cargo_van", "Cargo van"),
            List.of("container_20", "20 ft shipping container"), List.of("container_40", "40 ft shipping container"),
            List.of("container_40hc", "40 ft high-cube container"), List.of("eu_semi_136", "13.6 m European semi-trailer"));

    // ------------------------------------------------------------- what the surroundings supply

    /** Estimates the size of every pallet whose contents changed since its last estimate, in place. */
    @FunctionalInterface
    public interface PalletEstimates {
        void refresh(Map<String, Object> project);
    }

    /**
     * Checks a stored pallet loading plan again from its coordinates. Returns false, and marks the
     * plan invalid in place, when it no longer passes.
     */
    @FunctionalInterface
    public interface LoadPlanCheck {
        boolean recheck(Map<String, Object> record);
    }

    private static volatile PalletEstimates palletEstimates;
    private static volatile LoadPlanCheck loadPlanCheck;

    /**
     * Connects the two steps of opening a project that belong to the pallet arranging and the
     * pallet loading rules. Must be called once before a project is opened or re-checked.
     */
    public static void wire(PalletEstimates estimates, LoadPlanCheck check) {
        palletEstimates = estimates;
        loadPlanCheck = check;
    }

    /** Environment variables by name. */
    static volatile Function<String, String> environment = System::getenv;

    /**
     * Use this folder as the data folder from now on, as if {@code WAREHOUSECUBE_DATA_DIR} named
     * it. For a run that must not touch the user's preferences (the self-test of the program).
     */
    public static void useDataDir(Path folder) {
        String fixed = folder.toString();
        Function<String, String> before = environment;
        environment = name -> "WAREHOUSECUBE_DATA_DIR".equals(name) ? fixed : before.apply(name);
    }
    /** The time written as {@code saved_at}. */
    static volatile Supplier<Instant> clock = Instant::now;
    /** 32 random hexadecimal digits for new identifiers. */
    static volatile Supplier<String> randomHex = () -> UUID.randomUUID().toString().replace("-", "");

    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'+00:00'", Locale.ROOT).withZone(ZoneOffset.UTC);

    /** The current time in UTC to the second: {@code 2026-01-31T12:00:00+00:00}. */
    private static String now() {
        return TIMESTAMP.format(clock.get());
    }

    // ----------------------------------------------------------------------------- presets

    public static List<Map<String, Object>> presets() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (List<String> entry : PRESET_ORDER) {
            String key = entry.get(0);
            String label = entry.get(1);
            Map<String, Object> p = Presets.PRESETS_BY_KEY.get(key);
            Map<String, Object> truck = Planner.normalizeTruck(Py.dict(
                    "preset", key, "verified", false,
                    "length_cm", p.get("length_cm"), "width_cm", p.get("width_cm"), "height_cm", p.get("height_cm"),
                    "max_payload_kg", p.get("max_payload_kg"), "door_width_cm", p.get("door_width_cm"),
                    "door_height_cm", p.get("door_height_cm"), "front_support_cm", p.get("front_support_cm"),
                    "rear_support_cm", p.get("rear_support_cm"), "axle_count", p.get("axle_count")));
            if ((truck.get("front_support_cm") == null) != (truck.get("rear_support_cm") == null)) {
                truck.put("front_support_cm", null);
                truck.put("rear_support_cm", null);
            }
            truck.remove("id");
            truck.remove("name");
            out.add(Py.dict("key", key, "label", label, "note", p.get("note"), "native_units", p.get("native_units"),
                    "truck", truck));
        }
        return out;
    }

    // -------------------------------------------------------------------------- the data folder

    private static String env(String name) {
        String v = environment.apply(name);
        return v == null || v.isEmpty() ? null : v;
    }

    private static Path home() {
        String dir;
        if (java.io.File.separatorChar == '\\') {
            dir = env("USERPROFILE");
            if (dir == null && env("HOMEPATH") != null) {
                dir = Py.or(env("HOMEDRIVE"), "") + env("HOMEPATH");
            }
        } else {
            dir = env("HOME");
        }
        return Path.of(dir != null ? dir : System.getProperty("user.home"));
    }

    /**
     * The folder of the preferences and the saved trucks, created when it is not there:
     * {@code WAREHOUSECUBE_DATA_DIR} when that is set, otherwise {@code WarehouseCubeApp} under
     * {@code APPDATA} (or under {@code .config} in the home folder where there is no {@code APPDATA}).
     */
    public static Path dataDir() {
        String override = env("WAREHOUSECUBE_DATA_DIR");
        Path path;
        if (override != null) {
            path = Path.of(override);
        } else {
            String base = env("APPDATA");
            path = (base != null ? Path.of(base) : home().resolve(".config")).resolve("WarehouseCubeApp");
        }
        try {
            Files.createDirectories(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return path;
    }

    /** The document in a file, or {@code otherwise} when the file cannot be read or is not JSON. */
    static Object readJson(Path path, Object otherwise) {
        try {
            return parse(decode(Files.readAllBytes(path), 0));
        } catch (IOException | Json.JsonError e) {
            return otherwise;
        }
    }

    private static String decode(byte[] data, int from) throws CharacterCodingException {
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data, from, data.length - from)).toString();
    }

    /**
     * Reads JSON text as the stored files are read: strictly. A control character inside a text
     * and a number with leading zeros are not JSON, and a file that has one is not accepted.
     */
    private static Object parse(String text) {
        boolean inText = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inText) {
                if (c < 0x20) {
                    throw new Json.JsonError("Invalid control character at position " + i);
                }
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inText = false;
                }
            } else if (c == '"') {
                inText = true;
            } else if (c == '0' && i + 1 < text.length() && Character.isDigit(text.charAt(i + 1))) {
                char before = i > 0 ? text.charAt(i - 1) : ' ';
                if (before == '+' || before == '-') {
                    char sign = i > 1 ? text.charAt(i - 2) : ' ';
                    before = sign == 'e' || sign == 'E' ? sign : ' ';
                }
                if (!(Character.isDigit(before) || before == '.' || before == 'e' || before == 'E')) {
                    throw new Json.JsonError("Leading zero at position " + i);
                }
            }
        }
        return Json.loads(text);
    }

    /** Write next to the target and rename, so a crash never leaves half a file. */
    public static void writeAtomic(Path path, byte[] data) throws IOException {
        Path parent = path.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path tmp = Files.createTempFile(parent, ".~", ".tmp");
        try {
            try (FileChannel f = FileChannel.open(tmp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buffer = ByteBuffer.wrap(data);
                while (buffer.hasRemaining()) {
                    f.write(buffer);
                }
                f.force(true);
            }
            Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException | Error e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // the failure that is reported is the one of the writing
            }
            throw e;
        }
    }

    static void writeJson(Path path, Object value) {
        try {
            writeAtomic(path, Json.dumps(value, Json.style().indent(1)).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** What a loop over a document value goes through: the items of a list, the keys of an object, the characters of a text. */
    private static List<Object> each(Object v) {
        if (v instanceof List<?>) {
            return Py.list(v);
        }
        if (v instanceof Map<?, ?> m) {
            return new ArrayList<>(m.keySet());
        }
        if (v instanceof String s) {
            List<Object> out = new ArrayList<>();
            s.codePoints().forEach(c -> out.add(new String(Character.toChars(c))));
            return out;
        }
        throw new Values.Refused("a list was expected, not " + Values.repr(v));
    }

    /** Is the value one of the texts? Lists and objects cannot be looked up at all. */
    private static boolean among(Object v, Set<String> texts) {
        if (v instanceof List<?> || v instanceof Map<?, ?>) {
            throw new ClassCastException("a text was expected, not " + Values.repr(v));
        }
        return v instanceof String && texts.contains(v);
    }

    private static String first(String s, int codePoints) {
        return s.codePointCount(0, s.length()) <= codePoints ? s : s.substring(0, s.offsetByCodePoints(0, codePoints));
    }

    // ------------------------------------------------------------------------ preferences

    public static Map<String, Object> getPrefs() {
        Map<String, Object> stored = Py.map(readJson(dataDir().resolve("prefs.json"), new LinkedHashMap<String, Object>()));
        Map<String, Object> prefs = defaultPrefs();
        for (Map.Entry<String, Object> e : stored.entrySet()) {
            if (DEFAULT_PREFS.containsKey(e.getKey())) {
                prefs.put(e.getKey(), e.getValue());
            }
        }
        Map<String, Object> units = prefs.get("units") instanceof Map<?, ?> ? Py.map(prefs.get("units")) : new LinkedHashMap<>();
        prefs.put("units", cleanUnits(units));
        if (!(prefs.get("theme") instanceof String theme && List.of("light", "dark", "system").contains(theme))) {
            prefs.put("theme", "light");
        }
        if (!(prefs.get("viewer") instanceof Map<?, ?>)) {
            prefs.put("viewer", new LinkedHashMap<String, Object>());
        }
        return prefs;
    }

    private static Map<String, Object> cleanUnits(Map<String, Object> units) {
        Object length = units.get("length");
        Object weight = units.get("weight");
        return Py.dict("length", length instanceof String && LENGTH_UNITS.contains(length) ? length : "in",
                "weight", weight instanceof String && WEIGHT_UNITS.contains(weight) ? weight : "lb");
    }

    /**
     * Stores the given preferences (only the known ones; an object is merged into the stored
     * object of the same name) and returns the preferences as they now are.
     */
    public static Map<String, Object> setPrefs(Map<String, Object> changes) {
        Path path = dataDir().resolve("prefs.json");
        Object read = readJson(path, new LinkedHashMap<String, Object>());
        Map<String, Object> stored = read instanceof Map<?, ?> ? Py.map(read) : new LinkedHashMap<>();
        if (changes != null) {
            for (Map.Entry<String, Object> e : changes.entrySet()) {
                String key = e.getKey();
                Object value = e.getValue();
                if (DEFAULT_PREFS.containsKey(key)) {
                    if (value instanceof Map<?, ?> && stored.get(key) instanceof Map<?, ?>) {
                        Map<String, Object> merged = new LinkedHashMap<>(Py.map(stored.get(key)));
                        merged.putAll(Py.map(value));
                        stored.put(key, merged);
                    } else {
                        stored.put(key, value);
                    }
                }
            }
        }
        writeJson(path, stored);
        return getPrefs();
    }

    // -------------------------------------------------------------------- recent projects

    /** The last component of a path without its extension. */
    static String stem(String path) {
        String name = fileName(path);
        int i = name.lastIndexOf('.');
        return 0 < i && i < name.length() - 1 ? name.substring(0, i) : name;
    }

    private static String fileName(String path) {
        String rest = path;
        if (java.io.File.separatorChar == '\\') {
            rest = rest.replace('/', '\\');
            if (rest.startsWith("\\\\")) {                       // \\server\share is the drive
                int server = rest.indexOf('\\', 2);
                int share = server < 0 ? -1 : rest.indexOf('\\', server + 1);
                rest = share < 0 ? "" : rest.substring(share);
            } else if (rest.length() >= 2 && rest.charAt(1) == ':') {
                rest = rest.substring(2);
            }
            rest = rest.replace('\\', '/');
        }
        String name = "";
        for (String part : rest.split("/")) {
            if (!part.isEmpty() && !part.equals(".")) {
                name = part;
            }
        }
        return name;
    }

    private static boolean exists(String path) {
        try {
            return Files.exists(Path.of(path));
        } catch (InvalidPathException e) {
            return false;
        }
    }

    /**
     * The full path of a file as it is on the disk: absolute, without {@code .} and {@code ..},
     * links followed and names in the spelling of the disk as far as the path exists.
     */
    public static String resolved(String path) {
        Path p;
        try {
            p = Path.of(path).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return path;
        }
        Deque<Path> tail = new ArrayDeque<>();
        for (Path at = p; at != null; at = at.getParent()) {
            try {
                Path real = at.toRealPath();
                for (Path name : tail) {
                    real = real.resolve(name);
                }
                return real.toString();
            } catch (IOException | SecurityException e) {
                if (at.getFileName() == null) {
                    break;
                }
                tail.push(at.getFileName());
            }
        }
        return p.toString();
    }

    public static List<Map<String, Object>> getRecent() {
        Object stored = readJson(dataDir().resolve("prefs.json"), new LinkedHashMap<String, Object>());
        List<Map<String, Object>> out = new ArrayList<>();
        if (stored instanceof Map<?, ?> s) {
            for (Object item : each(s.containsKey("recent") ? s.get("recent") : new ArrayList<>())) {
                if (item instanceof Map<?, ?> && Py.truthy(Py.map(item).get("path"))) {
                    Map<String, Object> r = Py.map(item);
                    String path = (String) r.get("path");
                    out.add(Py.dict("path", path, "name", Py.truthy(r.get("name")) ? r.get("name") : stem(path),
                            "saved_at", r.get("saved_at"), "exists", exists(path)));
                }
            }
        }
        return out.size() > MAX_RECENT ? new ArrayList<>(out.subList(0, MAX_RECENT)) : out;
    }

    private static List<Object> recentWithout(Map<String, Object> stored, String path) {
        List<Object> recent = new ArrayList<>();
        for (Object r : each(stored.containsKey("recent") ? stored.get("recent") : new ArrayList<>())) {
            if (r instanceof Map<?, ?> m && !Values.eq(m.get("path"), path)) {
                recent.add(r);
            }
        }
        return recent;
    }

    /** Puts a project at the top of the recent list (once, under its full path) and returns the list. */
    public static List<Map<String, Object>> addRecent(String path, Object name) {
        Path file = dataDir().resolve("prefs.json");
        Object read = readJson(file, new LinkedHashMap<String, Object>());
        Map<String, Object> stored = read instanceof Map<?, ?> ? Py.map(read) : new LinkedHashMap<>();
        String full = resolved(path);
        List<Object> recent = recentWithout(stored, full);
        recent.add(0, Py.dict("path", full, "name", name, "saved_at", now()));
        stored.put("recent", recent.size() > MAX_RECENT ? new ArrayList<>(recent.subList(0, MAX_RECENT)) : recent);
        writeJson(file, stored);
        return getRecent();
    }

    public static List<Map<String, Object>> removeRecent(String path) {
        Path file = dataDir().resolve("prefs.json");
        Object read = readJson(file, new LinkedHashMap<String, Object>());
        if (read instanceof Map<?, ?>) {
            Map<String, Object> stored = Py.map(read);
            stored.put("recent", recentWithout(stored, path));
            writeJson(file, stored);
        }
        return getRecent();
    }

    // ----------------------------------------------------------------------- saved trucks

    public static List<Map<String, Object>> getCustomTrucks() {
        Object stored = readJson(dataDir().resolve("trucks.json"), new ArrayList<>());
        List<Map<String, Object>> out = new ArrayList<>();
        if (stored instanceof List<?> rows) {
            for (Object item : rows) {
                if (item instanceof Map<?, ?> && Py.truthy(Py.map(item).get("key")) && Py.map(item).get("truck") instanceof Map<?, ?>) {
                    Map<String, Object> row = Py.map(item);
                    Map<String, Object> truck = Planner.normalizeTruck(Py.map(row.get("truck")));
                    truck.remove("id");
                    truck.remove("name");
                    out.add(Py.dict("key", Values.str(row.get("key")),
                            "label", Values.str(Py.truthy(row.get("label")) ? row.get("label") : "Saved truck"), "truck", truck));
                }
            }
        }
        return out;
    }

    /**
     * Saves a truck configuration under a name: over the saved truck with the given key, or as a
     * new one. The truck must be usable.
     */
    public static List<Map<String, Object>> saveCustomTruck(Object label, Map<String, Object> truck, Object key) {
        String name = Values.strip(Py.truthy(label) ? (String) label : "");
        if (name.isEmpty()) {
            throw new Planner.PlanError("Give the saved truck a name.");
        }
        Map<String, Object> t = Planner.normalizeTruck(truck);
        List<Map<String, Object>> problems = Planner.truckProblems(t);
        if (!problems.isEmpty()) {
            throw new Planner.PlanError((String) problems.get(0).get("message"));
        }
        List<Map<String, Object>> rows = getCustomTrucks();
        Map<String, Object> entry = Py.dict("key", Py.truthy(key) ? key : "c-" + randomHex.get().substring(0, 8),
                "label", first(name, 80), "truck", t);
        boolean replaced = false;
        for (int i = 0; i < rows.size(); i++) {
            if (Values.eq(rows.get(i).get("key"), entry.get("key"))) {
                rows.set(i, entry);
                replaced = true;
            }
        }
        if (!replaced) {
            rows.add(entry);
        }
        writeJson(dataDir().resolve("trucks.json"), rows);
        return getCustomTrucks();
    }

    public static List<Map<String, Object>> deleteCustomTruck(Object key) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> r : getCustomTrucks()) {
            if (!Values.eq(r.get("key"), key)) {
                rows.add(r);
            }
        }
        writeJson(dataDir().resolve("trucks.json"), rows);
        return getCustomTrucks();
    }

    // ---------------------------------------------------------------------------- projects

    /** The file is not a usable WarehouseCube project. The message is for the user. */
    public static class ProjectError extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        public ProjectError(String message) {
            super(message);
        }
    }

    /** A project brought into the current shape, and the notices for the user. */
    public record Cleaned(Map<String, Object> project, List<String> notices) {
    }

    /** An entry of a record, which must be there. */
    private static Object item(Object record, String key) {
        if (!(record instanceof Map<?, ?> m) || !m.containsKey(key)) {
            throw new Values.Refused("'" + key + "' is missing");
        }
        return m.get(key);
    }

    private static long size(Object v) {
        if (v instanceof List<?> l) {
            return l.size();
        }
        if (v instanceof Map<?, ?> m) {
            return m.size();
        }
        if (v instanceof String s) {
            return s.codePointCount(0, s.length());
        }
        throw new Values.Refused("a list was expected, not " + Values.repr(v));
    }

    private static boolean lineInRange(Object row, Object lines) {
        Number n = Values.toInt(item(row, "line"));
        return Values.le(0L, n) && Values.lt(n, size(lines));
    }

    /** Is this stored plan complete enough to be looked at: placements with numbers that refer to its own lines? */
    static boolean planOk(Object plan) {
        try {
            if (!(plan instanceof Map<?, ?>) || !(item(plan, "placements") instanceof List<?>)) {
                return false;
            }
            Map<String, Object> p = Py.map(plan);
            Object lines = item(p, "lines");
            for (Object row : Py.list(p.get("placements"))) {
                if (!lineInRange(row, lines)) {
                    return false;
                }
                for (String k : List.of("x", "y", "z", "l", "w", "h")) {
                    Values.toFloat(item(row, k));
                }
            }
            if (p.containsKey("unplaced")) {
                Object unplaced = p.get("unplaced");
                if (!(unplaced instanceof List<?> || unplaced instanceof Map<?, ?> || unplaced instanceof String)) {
                    return false;
                }
                for (Object u : each(unplaced)) {
                    if (!lineInRange(u, lines)) {
                        return false;
                    }
                }
            }
            return item(p, "summary") instanceof Map<?, ?> && item(p, "truck") instanceof Map<?, ?>;
        } catch (Values.Refused e) {
            return false;
        }
    }

    public static Cleaned cleanProject(Object raw) {
        return cleanProject(raw, true);
    }

    /**
     * A project brought into the current shape, and notices for the user.
     *
     * <p>Structure is validated strictly (a file that is not a project is refused). Stored
     * plans are not trusted: each is re-checked from its coordinates, so a plan that was
     * edited outside the application cannot be shown as valid.
     */
    public static Cleaned cleanProject(Object rawDocument, boolean recheck) {
        List<String> notices = new ArrayList<>();
        if (!(rawDocument instanceof Map<?, ?>) || !PROJECT_FORMAT.equals(Py.map(rawDocument).get("format"))) {
            throw new ProjectError("This is not a WarehouseCube project file.");
        }
        Map<String, Object> raw = Py.map(rawDocument);
        Object version = raw.get("version");
        if (!Values.isWholeType(version) || Values.lt(version, 1L)) {
            throw new ProjectError("This project file has no valid version number.");
        }
        if (Values.gt(version, PROJECT_VERSION)) {
            throw new ProjectError("This project was saved by a newer version of WarehouseCubeApp (file version "
                    + Values.str(version) + "). Update the application to open it.");
        }
        for (String key : List.of("trucks", "lines")) {
            if (!(raw.get(key) instanceof List<?>)) {
                throw new ProjectError("The project file is damaged: '" + key + "' is missing.");
            }
        }
        List<Map<String, Object>> trucks = new ArrayList<>();
        List<Map<String, Object>> lines = new ArrayList<>();
        Map<String, Object> settings;
        try {
            for (Object t : Py.list(raw.get("trucks"))) {
                if (t instanceof Map<?, ?>) {
                    trucks.add(Planner.normalizeTruck(Py.map(t)));
                }
            }
            for (Object line : Py.list(raw.get("lines"))) {
                if (line instanceof Map<?, ?>) {
                    lines.add(Planner.normalizeLine(Py.map(line)));
                }
            }
            settings = Planner.normalizeSettings(
                    raw.get("settings") instanceof Map<?, ?> ? Py.map(raw.get("settings")) : new LinkedHashMap<>());
        } catch (Planner.PlanError e) {
            throw new ProjectError("The project file is damaged: " + e.getMessage());
        }
        if (trucks.size() != Py.list(raw.get("trucks")).size() || lines.size() != Py.list(raw.get("lines")).size()) {
            throw new ProjectError("The project file is damaged: it contains entries that are not trucks or freight.");
        }
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < trucks.size(); i++) {
            Map<String, Object> t = trucks.get(i);
            if (!Py.truthy(t.get("id")) || seen.contains((String) t.get("id"))) {
                t.put("id", "t-" + randomHex.get().substring(0, 8));
            }
            seen.add((String) t.get("id"));
            t.put("name", Py.truthy(t.get("name")) ? t.get("name") : "Truck " + (i + 1));
        }
        Set<String> known = new LinkedHashSet<>();
        for (Map<String, Object> line : lines) {
            known.add((String) line.get("id"));
        }
        if (known.size() != lines.size()) {
            throw new ProjectError("The project file is damaged: two freight records share an identifier.");
        }
        Map<String, Object> units = raw.get("units") instanceof Map<?, ?> ? Py.map(raw.get("units")) : new LinkedHashMap<>();
        List<Object> plans = new ArrayList<>();
        long dropped = 0;
        long invalid = 0;
        for (Object stored : each(Py.truthy(raw.get("plans")) ? raw.get("plans") : new ArrayList<>())) {
            if (!planOk(stored)) {
                dropped += 1;
                continue;
            }
            if (recheck) {
                Map<String, Object> plan = Py.map(stored);
                try {
                    boolean edited = Py.truthy(plan.get("edited"));
                    Map<String, Object> fresh = Planner.checkPlan(plan);
                    fresh.put("edited", edited);
                    fresh.put("notes", plan.get("notes") instanceof List<?> ? plan.get("notes") : fresh.get("notes"));
                    Map<String, Object> old = Py.map(plan.get("summary"));
                    Map<String, Object> summary = Py.map(fresh.get("summary"));
                    for (String key : List.of("runtime_s", "strategy", "variants_run", "variants_total")) {
                        if (old.containsKey(key)) {
                            summary.put(key, old.get(key));
                        }
                    }
                    if (Py.truthy(fresh.get("valid")) && !edited && old.get("result_statement") instanceof String) {
                        summary.put("result_statement", old.get("result_statement"));
                    }
                    invalid += Py.truthy(fresh.get("valid")) ? 0 : 1;
                    plans.add(fresh);
                } catch (Planner.NotARecord e) {
                    throw e;                                    // not a plan at all: a fault, not a plan to leave out
                } catch (IllegalArgumentException | Values.Refused | ClassCastException | NoSuchElementException e) {
                    dropped += 1;                               // a value of the wrong kind, or one that is missing
                }
            } else {
                plans.add(stored);
            }
        }
        if (dropped != 0) {
            notices.add(dropped + " stored loading plan" + (dropped != 1 ? "s were" : " was") + " unreadable and "
                    + "left out. Optimize again to make a new plan.");
        }
        if (invalid != 0) {
            notices.add(invalid + " stored loading plan" + (invalid != 1 ? "s do" : " does") + " not pass the checks "
                    + "and " + (invalid != 1 ? "are" : "is") + " marked invalid.");
        }
        List<Object> remaining = new ArrayList<>();
        for (Object entry : each(Py.truthy(raw.get("remaining")) ? raw.get("remaining") : new ArrayList<>())) {
            if (entry instanceof Map<?, ?> && among(Py.map(entry).get("line_id"), known)) {
                Map<String, Object> r = Py.map(entry);
                try {
                    Number count = Values.toInt(item(r, "count"));
                    Object reason = r.get("reason");
                    String otherwise = Values.str(Py.truthy(r.get("reason_text")) ? r.get("reason_text") : "");
                    if (reason instanceof List<?> || reason instanceof Map<?, ?>) {
                        continue;                                   // a reason that cannot be looked up
                    }
                    String text = reason instanceof String && Planner.UNPLACED_REASONS.containsKey(reason)
                            ? (String) Planner.UNPLACED_REASONS.get(reason) : otherwise;
                    remaining.add(Py.dict("line_id", r.get("line_id"), "count", count,
                            "reason", Values.str(Py.truthy(reason) ? reason : ""), "reason_text", text));
                } catch (Values.Refused e) {
                    // an entry without a usable count is left out
                }
            }
        }
        Object info = raw.get("import_info") instanceof Map<?, ?> ? raw.get("import_info") : null;
        Object active = raw.get("active_truck_id");
        Map<String, Object> project = Py.dict(
                "format", PROJECT_FORMAT, "version", PROJECT_VERSION,
                "name", first(Values.str(Py.truthy(raw.get("name")) ? raw.get("name") : "Untitled load"), 200),
                "units", cleanUnits(units),
                "trucks", trucks,
                "active_truck_id", among(active, seen) ? active : (trucks.isEmpty() ? null : trucks.get(0).get("id")),
                "lines", lines, "settings", settings, "plans", plans, "remaining", remaining, "import_info", info);
        // ---- packing status, pallets, consolidations and the pallet loading plan (file version 2).
        // A version 1 file has none of it: its freight starts as not packed, with no pallets.
        for (String key : List.of("pallets", "pallet_settings", "consolidations", "load")) {
            project.put(key, raw.get(key));
        }
        notices.addAll(Warehouse.normalize(project));
        if (recheck) {
            PalletEstimates estimates = palletEstimates;
            LoadPlanCheck check = loadPlanCheck;
            if (estimates == null || check == null) {
                throw new IllegalStateException("Storage.wire has not been called: a project cannot be re-checked "
                        + "without the pallet estimates and the pallet loading plan check.");
            }
            estimates.refresh(project);
            for (String key : List.of("plan", "pending")) {
                Object record = Py.map(project.get("load")).get(key);
                if (Py.truthy(record) && !check.recheck(Py.map(record))) {
                    notices.add("The stored pallet loading plan does not pass the checks and is marked invalid.");
                }
            }
            List<String> problems = Warehouse.account(project);
            if (!problems.isEmpty()) {
                notices.add("The pallet records of this file do not add up: " + problems.get(0));
            }
        }
        return new Cleaned(project, notices);
    }

    /**
     * The bytes of a project file: the project in the current shape with the versions of the
     * application and the engine and the time of saving, as compact JSON.
     */
    public static byte[] projectBytes(Map<String, Object> project) {
        Map<String, Object> merged = new LinkedHashMap<>(project);
        merged.put("format", PROJECT_FORMAT);
        merged.put("version", PROJECT_VERSION);
        Map<String, Object> clean = cleanProject(merged, false).project();
        clean.put("app_version", APP_VERSION);
        clean.put("engine_version", Engine.ENGINE_VERSION);
        clean.put("saved_at", now());
        return Json.dumps(clean, Json.style().compact().noNan()).getBytes(StandardCharsets.UTF_8);
    }

    /** Opens the bytes of a project file (UTF-8, with or without a byte order mark). */
    public static Cleaned loadProjectBytes(byte[] data) {
        if (data.length > MAX_PROJECT_BYTES) {
            throw new ProjectError("The project file is too large.");
        }
        Object raw;
        try {
            boolean mark = data.length >= 3 && (data[0] & 0xff) == 0xef && (data[1] & 0xff) == 0xbb && (data[2] & 0xff) == 0xbf;
            raw = parse(decode(data, mark ? 3 : 0));
        } catch (CharacterCodingException | Json.JsonError e) {
            throw new ProjectError("This is not a WarehouseCube project file, or it is damaged.");
        }
        return cleanProject(raw);
    }
}
