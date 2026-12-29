package com.warehousecube.app;

import com.warehousecube.core.Airbags;
import com.warehousecube.core.LoadPlan;
import com.warehousecube.core.Palletize;
import com.warehousecube.core.Planner;
import com.warehousecube.core.Presets;
import com.warehousecube.core.Values;
import com.warehousecube.core.Warehouse;
import com.warehousecube.engine.Engine;
import com.warehousecube.io.Exports;
import com.warehousecube.io.Importer;
import com.warehousecube.io.Storage;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * The one door between the interface and the backend: {@code call(method, params)}.
 *
 * <p>In the desktop application the interface calls this object directly (no network). In
 * development a small local server ({@code DevServer}) forwards to the same object.
 */
public final class Api implements Backend {
    static final int MAX_IMPORTS = 4;

    private final boolean desktop;
    /** The window's dialogs; set by the desktop shell. */
    private volatile Desktop window;
    private final Path outputDir;
    private final Jobs jobs = new Jobs();
    private final Map<String, Importer.Import> imports = new LinkedHashMap<>();
    private final Object lock = new Object();
    /** A project file given on the command line. */
    private volatile String startupProject;
    /** The interface has unsaved changes (asked about on closing). */
    private volatile boolean dirty;

    static {
        // opening a project and the pallet workbook ask the pallet arranging and pallet loading rules
        Storage.wire(Palletize::refresh, LoadPlan::recheck);
        Exports.wire(LoadPlan::results);
    }

    /** A backend without a window: files are written to {@code outputDir} (null: there is nowhere to save). */
    public Api(boolean desktop, String outputDir) {
        this.desktop = desktop;
        this.outputDir = outputDir != null && !outputDir.isEmpty() ? Path.of(outputDir) : null;
    }

    public Api(boolean desktop) {
        this(desktop, null);
    }

    public boolean desktop() {
        return desktop;
    }

    public void setWindow(Desktop window) {
        this.window = window;
    }

    public Path outputDir() {
        return outputDir;
    }

    public Jobs jobs() {
        return jobs;
    }

    public void setStartupProject(String path) {
        startupProject = path;
    }

    public boolean dirty() {
        return dirty;
    }

    public void setDirty(boolean dirty) {
        this.dirty = dirty;
    }

    // ------------------------------------------------------------------ entry point

    /** Run a method and answer with JSON text. Never throws. */
    @Override
    public String call(String method, String paramsJson) {
        Map<String, Object> result;
        try {
            Object params = paramsJson == null ? null : Values.strip(paramsJson).isEmpty() ? new LinkedHashMap<String, Object>()
                    : Json.loads(paramsJson);
            Map<String, Object> p = params instanceof Map<?, ?> ? Py.map(params) : new LinkedHashMap<>();
            result = dispatch(method == null ? "None" : method, p);
        } catch (Planner.PlanError | Importer.ImportFailure | Storage.ProjectError e) {
            result = refusal(e.getMessage());
        } catch (Exception | StackOverflowError | OutOfMemoryError e) {
            log(method, e);
            result = refusal(badRequest(e) ? "The request could not be handled: " + text(e) + "."
                    : "Something went wrong inside the application: " + text(e));
        }
        try {
            return Json.dumps(result, Json.style().noNan());
        } catch (Json.NotRepresentable e) {
            return Json.dumps(refusal("The result contained a number that cannot be shown."));
        }
    }

    private static Map<String, Object> refusal(String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("error", message);
        return out;
    }

    /**
     * Is this failure one of a request that cannot be handled as it is (a part that is missing,
     * a value that cannot be read as what it should be), as opposed to a fault inside.
     */
    static boolean badRequest(Throwable e) {
        return e instanceof Args.BadRequest || e instanceof Values.Refused || e instanceof IllegalArgumentException
                || e instanceof Json.JsonError || e instanceof Json.NotRepresentable || e instanceof NoSuchElementException
                || e instanceof NullPointerException;
    }

    private static String text(Throwable e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private Map<String, Object> dispatch(String method, Map<String, Object> p) throws IOException {
        switch (method) {
            case "bootstrap": return bootstrap();
            case "set_dirty": return setDirty(p);
            case "set_prefs": return setPrefs(p);
            case "save_custom_truck": return saveCustomTruck(p);
            case "delete_custom_truck": return deleteCustomTruck(p);
            case "check_truck": return checkTruck(p);
            case "import_open": return importOpen(p);
            case "import_preview": return importPreview(p);
            case "import_commit": return importCommit(p);
            case "template": return template(p);
            case "check_lines": return checkLines(p);
            case "input_hash": return inputHash(p);
            case "optimize_start": return optimizeStart(p);
            case "job_status": return jobStatus(p);
            case "job_cancel": return jobCancel(p);
            case "plan_check": return planCheck(p);
            case "plan_orientations": return planOrientations(p);
            case "wh_state": return whState(p);
            case "wh_apply": return whApply(p);
            case "wh_import": return whImport(p);
            case "wh_job_start": return whJobStart(p);
            case "wh_airbags": return whAirbags(p);
            case "phone_page": return phonePage(p);
            case "measure_card": return measureCard(p);
            case "export_pallets_xlsx": return exportPalletsXlsx(p);
            case "print_pallets": return printPallets(p);
            case "project_save": return projectSave(p);
            case "project_open": return projectOpen(p);
            case "project_open_bytes": return projectOpenBytes(p);
            case "recent_remove": return recentRemove(p);
            case "export_pdf": return exportPdf(p);
            case "export_xlsx": return exportXlsx(p);
            case "export_csv": return exportCsv(p);
            case "export_png": return exportPng(p);
            case "print_html": return printHtml(p);
            default: return refusal("Unknown method '" + method + "'.");
        }
    }

    private void log(String method, Throwable e) {
        try {
            StringWriter stack = new StringWriter();
            e.printStackTrace(new PrintWriter(stack));
            String entry = "\n--- " + LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                    + " " + method + "\n" + stack;
            Files.writeString(Storage.dataDir().resolve("errors.log"), entry, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException ignored) {
            // the log is a help, not a duty
        }
    }

    public void shutdown() {
        jobs.shutdown();
    }

    // --------------------------------------------------------------------- helpers

    static String safeName(Object name) {
        return safeName(name, "export");
    }

    /** A name that can be a file name: no characters the system refuses, at most 80 long. */
    static String safeName(Object name, String fallback) {
        String s = Py.truthy(name) ? Py.str(name) : "";
        s = s.replaceAll("[<>:\"/\\\\|?*\\x00-\\x1f]+", " ");
        int start = 0;
        int end = s.length();
        while (start < end && (s.charAt(start) == ' ' || s.charAt(start) == '.')) {
            start++;
        }
        while (end > start && (s.charAt(end - 1) == ' ' || s.charAt(end - 1) == '.')) {
            end--;
        }
        s = s.substring(start, end);
        if (s.codePointCount(0, s.length()) > 80) {
            s = s.substring(0, s.offsetByCodePoints(0, 80));
        }
        return s.isEmpty() ? fallback : s;
    }

    /** The bytes of a file sent as base64 text, or as a data URL. */
    static byte[] b64(Object data) {
        if (!(data instanceof String)) {
            throw new Planner.PlanError("The file could not be read.");
        }
        String s = (String) data;
        if (s.startsWith("data:")) {
            int comma = s.indexOf(',');
            if (comma < 0) {
                throw new IndexOutOfBoundsException("list index out of range");
            }
            s = s.substring(comma + 1);
        }
        byte[] out = new byte[s.length() / 4 * 3 + 3];
        int n = 0;
        int quad = 0;
        int left = 0;
        int pads = 0;
        boolean complete = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c > 127) {
                throw new Planner.PlanError("The file could not be read.");
            }
        }
        for (int i = 0; i < s.length() && !complete; i++) {
            char c = s.charAt(i);
            if (c == '=') {
                // padding that completes a group ends the data; padding anywhere else is passed over
                if (quad >= 2 && quad + ++pads >= 4) {
                    complete = true;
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
                    out[n++] = (byte) ((left << 2) | (v >> 4));
                    left = v & 0x0f;
                }
                case 2 -> {
                    quad = 3;
                    out[n++] = (byte) ((left << 4) | (v >> 2));
                    left = v & 0x03;
                }
                default -> {
                    quad = 0;
                    out[n++] = (byte) ((left << 6) | v);
                    left = 0;
                }
            }
        }
        if (!complete && quad != 0) {
            throw new Planner.PlanError("The file could not be read.");
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /** A path named in a request. */
    private static Path pathOf(Object path) {
        if (!(path instanceof String)) {
            throw new Args.BadRequest("argument should be a str or an os.PathLike object where __fspath__ returns a str, not '"
                    + Args.kind(path) + "'");
        }
        return Path.of((String) path);
    }

    private static final String BAD_NAME = "The filename, directory name, or volume label syntax is incorrect";

    private static Planner.PlanError notSaved(String reason) {
        return new Planner.PlanError("The file could not be saved: " + reason + ". Check that it is not open in "
                + "another program and that you may write to that folder.");
    }

    /** The reason of a failed write, in the system's words where it gave any. */
    private static String reason(IOException e) {
        if (e instanceof FileSystemException f && f.getReason() != null && !f.getReason().isEmpty()) {
            String r = f.getReason().strip();
            while (r.endsWith(".")) {
                r = r.substring(0, r.length() - 1);
            }
            return r;
        }
        if (e instanceof AccessDeniedException a) {
            // refused while the finished file was moved into place, or before anything was written
            return a.getOtherFile() != null ? "Access is denied" : "Permission denied";
        }
        if (e instanceof NoSuchFileException) {
            return "The system cannot find the path specified";
        }
        if (e instanceof FileAlreadyExistsException) {
            return "Cannot create a file when that file already exists";
        }
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    /** The system's dialog for a file to save to or to open; null when the user chose nothing. */
    private String dialog(String kind, String filename, List<String> types) {
        Desktop w = window;
        String chosen = "SAVE".equals(kind) ? w.saveDialog(filename, types) : w.openDialog(types);
        return chosen == null || chosen.isEmpty() ? null : chosen;
    }

    /** Write {@code data} where the user chooses (or to {@code path}). */
    private Map<String, Object> save(byte[] data, Object name, String kind, String extension, Object path) {
        String filename = safeName(name) + extension;
        Path target;
        if (Py.truthy(path)) {
            try {
                target = pathOf(path);
            } catch (InvalidPathException e) {
                throw notSaved(BAD_NAME);
            }
        } else if (desktop && window != null) {
            String chosen = dialog("SAVE", filename, List.of(kind + " (*" + extension + ")", "All files (*.*)"));
            if (chosen == null) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("ok", true);
                out.put("cancelled", true);
                return out;
            }
            target = Path.of(chosen);
            String last = target.getFileName() == null ? "" : target.getFileName().toString();
            if (!suffix(last).toLowerCase(Locale.ROOT).equals(extension)) {
                target = target.resolveSibling(last + extension);
            }
        } else {
            if (outputDir == null) {
                throw new Planner.PlanError("There is nowhere to save the file.");
            }
            try {
                Files.createDirectories(outputDir);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            target = outputDir.resolve(filename);
        }
        try {
            Storage.writeAtomic(target, data);
        } catch (InvalidPathException e) {
            throw notSaved(BAD_NAME);
        } catch (IOException e) {
            throw notSaved(reason(e));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("saved", target.toString());
        if (!desktop) {
            out.put("download", "/api/file/" + target.getFileName());
        }
        return out;
    }

    /** The ending of a file name, with its dot ("" when it has none; a leading dot is no ending). */
    static String suffix(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1 ? name.substring(dot) : "";
    }

    /** A file name without its ending. */
    static String stem(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 && dot < name.length() - 1 ? name.substring(0, dot) : name;
    }

    private static Map<String, Object> ok() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        return out;
    }

    // ------------------------------------------------------------------- bootstrap

    private Map<String, Object> bootstrap() {
        Map<String, Object> out = ok();
        out.put("app_version", Storage.APP_VERSION);
        out.put("engine_version", Engine.ENGINE_VERSION);
        out.put("desktop", desktop);
        out.put("presets", Storage.presets());
        out.put("custom_trucks", Storage.getCustomTrucks());
        out.put("freight_types", Presets.FREIGHT_TYPES);
        out.put("structure_kinds", Planner.STRUCTURE_KINDS);
        out.put("modes", Planner.SEARCH_MODES);
        out.put("objectives", Planner.OBJECTIVES);
        out.put("import_fields", Importer.FIELDS);
        out.put("length_units", Storage.LENGTH_UNITS);
        out.put("weight_units", Storage.WEIGHT_UNITS);
        out.put("unplaced_reasons", Planner.UNPLACED_REASONS);
        out.put("default_settings", Planner.DEFAULT_SETTINGS);
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("max_units", Planner.MAX_UNITS);
        limits.put("max_import_rows", Importer.MAX_ROWS);
        limits.put("max_time_limit_s", Planner.MAX_TIME_LIMIT_S);
        out.put("limits", limits);
        out.put("stack_modes", Warehouse.STACK_MODES);
        out.put("consolidation_strategies", Warehouse.STRATEGIES);
        out.put("pallet_settings", Warehouse.PALLET_SETTINGS);
        out.put("exception_reasons", Warehouse.EXCEPTIONS);
        out.put("prefs", Storage.getPrefs());
        out.put("recent", Storage.getRecent());
        out.put("startup_project", startupProject);
        return out;
    }

    private Map<String, Object> setDirty(Map<String, Object> p) {
        dirty = Py.truthy(p.get("dirty"));
        return ok();
    }

    private Map<String, Object> setPrefs(Map<String, Object> p) {
        Map<String, Object> out = ok();
        out.put("prefs", Storage.setPrefs(Args.recordOrEmpty(p.get("prefs"), "items")));
        return out;
    }

    private Map<String, Object> saveCustomTruck(Map<String, Object> p) {
        Object label = p.get("label");
        if (Py.truthy(label) && !(label instanceof String)) {
            throw new Args.WrongKind(label, "strip");
        }
        Object truck = p.get("truck");
        if (Py.truthy(truck) && !(truck instanceof Map<?, ?>) && label != null && !Values.strip((String) label).isEmpty()) {
            throw new Args.WrongKind(truck, "items");
        }
        Map<String, Object> out = ok();
        out.put("custom_trucks", Storage.saveCustomTruck(label, truck instanceof Map<?, ?> ? Py.map(truck) : new LinkedHashMap<>(),
                p.get("key")));
        return out;
    }

    private Map<String, Object> deleteCustomTruck(Map<String, Object> p) {
        Map<String, Object> out = ok();
        out.put("custom_trucks", Storage.deleteCustomTruck(Py.str(p.get("key"))));
        return out;
    }

    private Map<String, Object> checkTruck(Map<String, Object> p) {
        Map<String, Object> truck = Planner.normalizeTruck(Args.recordOrEmpty(p.get("truck"), "items"));
        List<Map<String, Object>> problems = Planner.truckProblems(truck);
        Double usable = problems.isEmpty() ? (Double) Py.round(Planner.effectiveTruck(truck).usableVolume() / 1e6, 4) : null;
        Map<String, Object> out = ok();
        out.put("problems", problems);
        out.put("usable_volume_m3", usable);
        out.put("truck", truck);
        return out;
    }

    // ---------------------------------------------------------------------- import

    private Importer.Import imported(Object token) {
        Importer.Import imp;
        synchronized (lock) {
            imp = imports.get(Py.str(token));
        }
        if (imp == null) {
            throw new Importer.ImportFailure("That file is no longer open. Choose the file again.");
        }
        return imp;
    }

    private Map<String, Object> importOpen(Map<String, Object> p) {
        Object filename = p.get("filename");
        Object data = p.get("data_b64");
        Importer.Import imp = new Importer.Import(Py.truthy(filename) ? Py.str(filename) : "", b64(Py.truthy(data) ? data : ""));
        synchronized (lock) {
            imports.put(imp.token, imp);
            List<String> tokens = new ArrayList<>(imports.keySet());
            for (String old : tokens.subList(0, Math.max(0, tokens.size() - MAX_IMPORTS))) {
                imports.remove(old);
            }
        }
        return Importer.publicResult(imp.analyse());
    }

    private Map<String, Object> importPreview(Map<String, Object> p) {
        Importer.Import imp = imported(p.get("token"));
        imp.apply(p);
        return Importer.publicResult(imp.analyse());
    }

    private Map<String, Object> importCommit(Map<String, Object> p) {
        Importer.Import imp = imported(p.get("token"));
        imp.apply(p);
        return imp.commit(Py.truthy(p.get("skip_invalid")));
    }

    private Map<String, Object> template(Map<String, Object> p) {
        String units = "metric".equals(p.get("units")) ? "metric" : "imperial";
        if ("csv".equals(p.get("format"))) {
            return save(Importer.templateCsv(units), "WarehouseCube-Excel-Template", "CSV file", ".csv", null);
        }
        return save(Importer.templateXlsx(units), "WarehouseCube-Excel-Template", "Excel workbook", ".xlsx", null);
    }

    // --------------------------------------------------------------------- freight

    private Map<String, Object> checkLines(Map<String, Object> p) {
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Object line : Args.each(p.get("lines"))) {
            lines.add(Planner.normalizeLine(Args.record(line, "items")));
        }
        List<Map<String, Object>> problems = new ArrayList<>();
        for (Map<String, Object> line : lines) {
            problems.addAll(Planner.lineProblems(line));
        }
        Map<Planner.DuplicateKey, Object> seen = new HashMap<>();
        for (Map<String, Object> line : lines) {
            Planner.DuplicateKey key = Planner.duplicateKey(line);
            if (Py.truthy(line.get("sku")) && seen.containsKey(key)) {
                Map<String, Object> problem = new LinkedHashMap<>();
                problem.put("line_id", line.get("id"));
                problem.put("field", "sku");
                problem.put("severity", "warning");
                problem.put("message", "Duplicate record: same SKU, order and destination as another record.");
                problems.add(problem);
            }
            seen.putIfAbsent(key, line.get("id"));
        }
        Map<String, Object> out = ok();
        out.put("problems", problems);
        out.put("summary", Planner.linesSummary(lines));
        out.put("lines", lines);
        return out;
    }

    private Map<String, Object> inputHash(Map<String, Object> p) {
        List<Object> given;
        if (p.get("trucks") != null) {
            given = Args.iterate(p.get("trucks"));
        } else {
            given = new ArrayList<>();
            given.add(Py.truthy(p.get("truck")) ? p.get("truck") : new LinkedHashMap<String, Object>());
        }
        Map<String, Object> settings = Planner.normalizeSettings(Args.record(p.get("settings"), "items"));
        List<Map<String, Object>> trucks = new ArrayList<>();
        for (Object t : given) {
            trucks.add(Planner.normalizeTruck(Args.record(t, "items")));
        }
        if ("single".equals(settings.get("planning")) && trucks.size() > 1) {
            trucks = new ArrayList<>(trucks.subList(0, 1));
        }
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Object line : Args.each(p.get("lines"))) {
            lines.add(Planner.normalizeLine(Args.record(line, "items")));
        }
        Map<String, Object> out = ok();
        out.put("hash", Planner.inputHash(trucks, lines, settings));
        return out;
    }

    // ---------------------------------------------------------------- optimization

    private Map<String, Object> optimizeStart(Map<String, Object> p) {
        Map<String, Object> out = ok();
        out.put("job_id", jobs.start(p).id);
        return out;
    }

    private Map<String, Object> jobStatus(Map<String, Object> p) {
        return jobs.get(Py.str(p.get("job_id"))).status();
    }

    private Map<String, Object> jobCancel(Map<String, Object> p) {
        Jobs.Job job = jobs.get(Py.str(p.get("job_id")));
        job.cancel();
        return job.status();
    }

    private Map<String, Object> planCheck(Map<String, Object> p) {
        Map<String, Object> out = ok();
        out.put("plan", Planner.checkPlan(Args.recordOrEmpty(p.get("plan"), "get")));
        return out;
    }

    private Map<String, Object> planOrientations(Map<String, Object> p) {
        Number line = Values.toInt(p.containsKey("line") ? p.get("line") : (Object) (-1L));
        long index = line instanceof BigInteger big ? (big.signum() < 0 ? -1L : Long.MAX_VALUE) : line.longValue();
        Map<String, Object> out = ok();
        out.put("orientations", Planner.orientations(Args.recordOrEmpty(p.get("plan"), "get"), index));
        return out;
    }

    // --------------------------------------------- packing status, pallets, pallet loading

    private static final List<String> WH_KEYS = List.of("lines", "pallets", "pallet_settings", "consolidations", "load");

    /**
     * The warehouse part of the project after a change, with everything the interface shows
     * about it worked out here (so the rules live in one place).
     */
    private static Map<String, Object> whAnswer(Map<String, Object> project, String message) {
        Palletize.refresh(project);
        List<Map<String, Object>> views = Warehouse.views(project);
        List<Map<String, Object>> pallets = Py.maps(project.get("pallets"));
        for (int i = 0; i < views.size() && i < pallets.size(); i++) {
            Map<String, Object> v = views.get(i);
            v.put("capacity", Palletize.stackCapacity(project, pallets.get(i), v));
            v.put("eligible", Palletize.eligible(project, pallets.get(i)));
        }
        Map<String, Object> out = ok();
        Map<String, Object> part = new LinkedHashMap<>();
        for (String k : WH_KEYS) {
            part.put(k, Args.required(project, k));
        }
        out.put("project", part);
        out.put("views", views);
        out.put("totals", Warehouse.totals(project));
        out.put("orders", Warehouse.orderRows(project));
        out.put("review", LoadPlan.review(project));
        out.put("results", LoadPlan.results(project));
        if (message != null && !message.isEmpty()) {
            out.put("message", message);
        }
        return out;
    }

    /** Every action on the pallets: the warehouse's own, the pallet arranging ones and the pallet loading ones. */
    private static Map<String, Warehouse.Action> actions() {
        Map<String, Warehouse.Action> all = new LinkedHashMap<>(Palletize.ACTIONS);
        all.putAll(LoadPlan.ACTIONS);
        return all;
    }

    private Map<String, Object> whState(Map<String, Object> p) {
        return whAnswer(Warehouse.prepare(Args.project(p.get("project"))), null);
    }

    private Map<String, Object> whApply(Map<String, Object> p) {
        Object action = p.get("action");
        if (Py.truthy(action) && !(action instanceof Map<?, ?>)) {
            throw new Args.WrongKind(action, "get");
        }
        Warehouse.Result done = Warehouse.apply(Args.project(p.get("project")), Args.recordOrEmpty(action, "get"), actions());
        return whAnswer(done.project(), done.message());
    }

    private Map<String, Object> whImport(Map<String, Object> p) {
        List<Map<String, Object>> lines = new ArrayList<>();
        for (Object line : Args.each(p.get("lines"))) {
            lines.add(Args.mustBeRecord(line, "get"));
        }
        List<Map<String, Object>> pallets = new ArrayList<>();
        for (Object pallet : Args.each(p.get("pallets"))) {
            pallets.add(Args.mustBeRecord(pallet, "get"));
        }
        Warehouse.Result done = Warehouse.mergeImport(Args.project(p.get("project")), lines, pallets,
                Py.truthy(p.get("mode")) ? Py.str(p.get("mode")) : "replace");
        return whAnswer(done.project(), done.message());
    }

    private Map<String, Object> whJobStart(Map<String, Object> p) {
        Object kind = p.get("kind");
        if (!"load_plan".equals(kind) && !"consolidate".equals(kind)) {
            throw new Planner.PlanError("That kind of job is not known.");
        }
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("kind", kind);
        request.put("project", Py.truthy(p.get("project")) ? p.get("project") : new LinkedHashMap<String, Object>());
        request.put("request", Py.truthy(p.get("request")) ? p.get("request") : new LinkedHashMap<String, Object>());
        Map<String, Object> out = ok();
        out.put("job_id", jobs.start(request).id);
        return out;
    }

    /**
     * The airbags of a pallet loading plan of the project: the empty floor inside the load
     * that is wide enough for airbags, the bags that fill it, and how much space they take up.
     * {@code which} is "pending" (the new plan that waits for a decision) or "approved"; without
     * it the plan the Load Planner shows first: the pending one, else the approved one.
     * {@code min_gap_cm} and {@code max_gap_cm} are optional. Nothing is changed or stored.
     */
    private Map<String, Object> whAirbags(Map<String, Object> p) {
        Map<String, Object> project = Args.project(p.get("project"));
        Map<String, Object> load = Args.recordOrEmpty(project.get("load"), "get");
        Object which = p.get("which");
        if (which != null && !"pending".equals(which) && !"approved".equals(which)) {
            throw new Planner.PlanError("That plan is not known: ask for the pending or the approved plan.");
        }
        Map<String, Object> pending = Args.record(load.get("pending"), "get");
        Map<String, Object> approved = Args.record(load.get("plan"), "get");
        Map<String, Object> record = "pending".equals(which) ? pending : "approved".equals(which) ? approved : pending != null ? pending : approved;
        if (record == null) {
            throw new Planner.PlanError(which == null ? "There is no pallet loading plan yet. Plan the load first."
                    : "There is no " + which + " pallet loading plan.");
        }
        Map<String, Object> options = new LinkedHashMap<>();
        for (String k : List.of("min_gap_cm", "max_gap_cm")) {
            if (p.get(k) != null) {
                options.put(k, p.get(k));
            }
        }
        Map<String, Object> airbags;
        try {
            airbags = Airbags.of(record, null, options);
        } catch (IllegalArgumentException e) {
            throw new Planner.PlanError(e.getMessage());
        }
        Map<String, Object> out = ok();
        out.put("plan_id", record.get("id"));
        out.put("which", record == pending ? "pending" : "approved");
        out.put("airbags", airbags);
        return out;
    }

    /**
     * The page of the loader's phone as one file that carries the plan it is given ({@code state}:
     * the document the phone shows) and needs no connection: saved where the user chooses, like
     * every file. Nothing of the project is read or changed.
     */
    private Map<String, Object> phonePage(Map<String, Object> p) {
        Map<String, Object> state = Args.record(p.get("state"), "get");
        if (state == null || !(state.get("version") instanceof String)) {
            throw new Planner.PlanError("There is no plan to save for the phone.");
        }
        byte[] data = PhoneServer.offlinePage(Json.dumps(state, Json.style().noNan())).getBytes(StandardCharsets.UTF_8);
        return save(data, (Py.truthy(state.get("project")) ? Py.str(state.get("project")) : "Load") + " - loading on the phone", "Web page", ".html", null);
    }

    /** The measuring card for the loader's phone, as a page to print: {@code paper} letter or a4. */
    private Map<String, Object> measureCard(Map<String, Object> p) {
        MeasureCard.Paper paper = MeasureCard.Paper.of(p.get("paper") instanceof String name ? name : null);
        return save(MeasureCard.pdf(paper), "Measuring card - " + (paper == MeasureCard.Paper.A4 ? "A4" : "Letter"), "PDF document", ".pdf", null);
    }

    /** The project of a request about pallets: prepared, with the estimate of every pallet up to date. */
    private static Map<String, Object> refreshed(Map<String, Object> p) {
        Map<String, Object> project = Warehouse.prepare(Args.project(p.get("project")));
        Palletize.refresh(project);
        return project;
    }

    private Map<String, Object> exportPalletsXlsx(Map<String, Object> p) {
        Map<String, Object> project = refreshed(p);
        byte[] data = Exports.palletsXlsxBytes(project, Args.record(p.get("units"), "get"));
        return save(data, (Py.truthy(project.get("name")) ? Py.str(project.get("name")) : "Load") + " - pallets and loading",
                "Excel workbook", ".xlsx", null);
    }

    /**
     * A printable page: {@code what} is "labels" (pallet labels, optionally only {@code labels}),
     * "loading" (the pallet loading steps) or "transfers" (a consolidation's transfer list).
     */
    private Map<String, Object> printPallets(Map<String, Object> p) {
        Map<String, Object> project = refreshed(p);
        Map<String, Object> out = ok();
        out.put("html", Exports.palletsHtml(project, Py.truthy(p.get("what")) ? Py.str(p.get("what")) : "labels",
                Args.record(p.get("units"), "get"), p.get("labels"), p.get("id")));
        return out;
    }

    // ----------------------------------------------------------------------- files

    private Map<String, Object> projectSave(Map<String, Object> p) {
        Map<String, Object> project = Args.spread(p.get("project"));
        byte[] data = Storage.projectBytes(project);
        Map<String, Object> out = save(data, Py.truthy(project.get("name")) ? project.get("name") : "Untitled load",
                "WarehouseCube project", Storage.PROJECT_EXTENSION, p.get("path"));
        if (Py.truthy(out.get("saved"))) {
            String saved = (String) out.get("saved");
            Path file = Path.of(saved).getFileName();
            out.put("recent", Storage.addRecent(saved, Py.truthy(project.get("name")) ? Py.str(project.get("name"))
                    : stem(file == null ? "" : file.toString())));
        }
        return out;
    }

    private Map<String, Object> opened(byte[] data, String path) {
        Storage.Cleaned cleaned = Storage.loadProjectBytes(data);
        Map<String, Object> out = ok();
        out.put("project", cleaned.project());
        out.put("path", path);
        out.put("notices", cleaned.notices());
        out.put("recent", path != null && !path.isEmpty() ? Storage.addRecent(path, cleaned.project().get("name")) : Storage.getRecent());
        return out;
    }

    private Map<String, Object> projectOpen(Map<String, Object> p) {
        Object path = p.get("path");
        if (!Py.truthy(path)) {
            if (!(desktop && window != null)) {
                throw new Storage.ProjectError("Choose a project file to open.");
            }
            path = dialog("OPEN", "", List.of("WarehouseCube project (*" + Storage.PROJECT_EXTENSION + ")", "All files (*.*)"));
            if (path == null) {
                Map<String, Object> out = ok();
                out.put("cancelled", true);
                return out;
            }
        }
        byte[] data;
        Path file;
        boolean tooLarge;
        try {
            file = pathOf(path);
            tooLarge = Files.size(file) > Storage.MAX_PROJECT_BYTES;
            data = tooLarge ? null : Files.readAllBytes(file);
        } catch (IOException | UncheckedIOException | SecurityException | InvalidPathException e) {
            Storage.removeRecent(Py.str(path));
            throw new Storage.ProjectError("The project file could not be found or read. It may have been moved or "
                    + "deleted.");
        }
        if (tooLarge) {
            throw new Storage.ProjectError("The project file is too large.");
        }
        return opened(data, Storage.resolved(file.toString()));
    }

    private Map<String, Object> projectOpenBytes(Map<String, Object> p) {
        Object data = p.get("data_b64");
        return opened(b64(Py.truthy(data) ? data : ""), null);
    }

    private Map<String, Object> recentRemove(Map<String, Object> p) {
        Map<String, Object> out = ok();
        out.put("recent", Storage.removeRecent(Py.str(p.get("path"))));
        return out;
    }

    /** The project of a report: cleaned and with every plan checked again, whatever the interface sent. */
    private Map<String, Object> reportProject(Map<String, Object> p) {
        Map<String, Object> raw = new LinkedHashMap<>(Args.spread(p.get("project")));
        raw.put("format", Storage.PROJECT_FORMAT);
        raw.put("version", Storage.PROJECT_VERSION);
        return Storage.cleanProject(raw, true).project();
    }

    private Map<String, Object> exportPdf(Map<String, Object> p) {
        Map<String, Object> project = reportProject(p);
        byte[] data = Exports.pdfBytes(project, p.get("plan_ids"), Args.record(p.get("units"), "get"), Args.record(p.get("images"), "get"));
        return save(data, Py.str(project.get("name")) + " - loading report", "PDF document", ".pdf", null);
    }

    private Map<String, Object> exportXlsx(Map<String, Object> p) {
        Map<String, Object> project = reportProject(p);
        byte[] data = Exports.xlsxBytes(project, p.get("plan_ids"), Args.record(p.get("units"), "get"));
        return save(data, Py.str(project.get("name")) + " - loading report", "Excel workbook", ".xlsx", null);
    }

    private Map<String, Object> exportCsv(Map<String, Object> p) {
        Map<String, Object> project = reportProject(p);
        byte[] data = Exports.csvBytes(project, p.get("plan_ids"), Args.record(p.get("units"), "get"));
        return save(data, Py.str(project.get("name")) + " - freight assignment", "CSV file", ".csv", null);
    }

    private Map<String, Object> exportPng(Map<String, Object> p) {
        Object image = p.get("image");
        byte[] data = b64(Py.truthy(image) ? image : "");
        byte[] magic = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
        if (data.length < 8 || !java.util.Arrays.equals(java.util.Arrays.copyOf(data, 8), magic)) {
            throw new Planner.PlanError("The picture of the trailer could not be made.");
        }
        return save(data, Py.truthy(p.get("suggested_name")) ? p.get("suggested_name") : "trailer", "PNG image", ".png", null);
    }

    private Map<String, Object> printHtml(Map<String, Object> p) {
        Map<String, Object> project = reportProject(p);
        Map<String, Object> out = ok();
        out.put("html", Exports.printHtml(project, p.get("plan_ids"), Args.record(p.get("units"), "get"), Args.record(p.get("images"), "get")));
        return out;
    }
}
