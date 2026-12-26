package com.warehousecube.app;

import com.warehousecube.io.Importer;
import com.warehousecube.io.Storage;
import com.warehousecube.util.Json;
import com.warehousecube.util.Py;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The whole backend, end to end, in the packaged program: import, optimize (in the background
 * job), check, save, reopen, export, then packing status, pallets, consolidation and loading by
 * pallet. No window. The result is written as JSON:
 *
 * <pre>{@code {"ok": true, "app_version": "...", "frozen": true, "steps": [{"step": "...", "ok": true, "detail": "..."}]}}</pre>
 *
 * It works in a temporary folder of its own, preferences and saved trucks included; the user's
 * data folder is not touched.
 */
public final class SelfTest {
    private final List<Object> steps = new ArrayList<>();
    private boolean ok = true;
    private Api api;

    private SelfTest() {
    }

    /** Run every step and write the result to {@code out}. Returns the exit code: 0 when all of it worked. */
    public static int run(String out) {
        SelfTest test = new SelfTest();
        Map<String, Object> result = test.result();
        try {
            Files.writeString(Path.of(out), Json.dumps(result, Json.style().indent(1)), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return 1;
        }
        return test.ok ? 0 : 1;
    }

    /** Run every step; the document that {@link #run} writes. */
    public static Map<String, Object> runSteps() {
        return new SelfTest().result();
    }

    private Map<String, Object> result() {
        try {
            Path work = Files.createTempDirectory("wcapp-selftest-");
            Storage.useDataDir(work.resolve("data"));
            api = new Api(false, work.resolve("out").toString());
            everything(work);
        } catch (Exception | StackOverflowError e) {
            StringWriter trace = new StringWriter();
            e.printStackTrace(new PrintWriter(trace));
            String text = trace.toString();
            step("unexpected error", false, text.length() > 300 ? text.substring(0, 300) : text);
        } finally {
            if (api != null) {
                api.shutdown();
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", ok);
        out.put("app_version", Storage.APP_VERSION);
        out.put("frozen", System.getProperty("jpackage.app-path") != null);
        out.put("steps", steps);
        return out;
    }

    private Map<String, Object> call(String method, Object... params) {
        return Py.map(Json.loads(api.call(method, Json.dumps(Py.dict(params)))));
    }

    private void step(String name, Object passed, Object detail) {
        boolean good = Py.truthy(passed);
        ok = ok && good;
        String text = Py.str(detail);
        steps.add(Py.dict("step", name, "ok", good, "detail", text.length() > 300 ? text.substring(0, 300) : text));
    }

    private static Object or(Object first, Object second) {
        return Py.truthy(first) ? first : second;
    }

    private static Object error(Map<String, Object> answer) {
        return answer.containsKey("error") ? answer.get("error") : "";
    }

    private static boolean large(Map<String, Object> saved) throws IOException {
        return Py.truthy(saved.get("saved")) && Files.size(Path.of((String) saved.get("saved"))) > 500;
    }

    /** Ask about a job until it no longer runs (two minutes at most). */
    private Map<String, Object> finished(Map<String, Object> started) throws InterruptedException {
        Map<String, Object> status = new LinkedHashMap<>();
        long end = System.currentTimeMillis() + 120_000;
        while (Py.truthy(started.get("ok")) && System.currentTimeMillis() < end) {
            status = call("job_status", "job_id", started.get("job_id"));
            if (!"running".equals(status.get("state"))) {
                break;
            }
            Thread.sleep(200);
        }
        return status;
    }

    private void everything(Path work) throws IOException, InterruptedException {
        Map<String, Object> boot = call("bootstrap");
        step("bootstrap", boot.get("ok"), "app " + Py.str(boot.get("app_version")) + ", engine " + Py.str(boot.get("engine_version")));
        URL look = SelfTest.class.getResource("/com/warehousecube/ui/theme.css");
        step("interface files are bundled", look != null, look);
        String data = Base64.getEncoder().encodeToString(Importer.templateXlsx("imperial"));
        Map<String, Object> prev = call("import_open", "filename", "template.xlsx", "data_b64", data);
        step("read Excel workbook", Py.truthy(prev.get("ok")) && !Py.truthy(prev.get("needs")), error(prev));
        Object committed = call("import_commit", "token", prev.get("token"), "skip_invalid", false).get("lines");
        List<Object> lines = Py.truthy(committed) ? Py.list(committed) : new ArrayList<>();
        step("import freight", lines.size() == 4, lines.size() + " records");
        boolean legacy;
        try {
            Class.forName("org.apache.poi.hssf.usermodel.HSSFWorkbook");
            legacy = true;
        } catch (ClassNotFoundException | LinkageError e) {
            legacy = false;
        }
        step("legacy .xls reader is bundled", legacy, "");
        Map<String, Object> truck = new LinkedHashMap<>(Py.map(Py.maps(boot.get("presets")).get(0).get("truck")));
        truck.put("id", "t1");
        truck.put("name", "Trailer 1");
        Map<String, Object> units = Py.dict("length", "in", "weight", "lb");
        Map<String, Object> job = call("optimize_start", "trucks", List.of(truck), "lines", lines, "settings", Py.dict("mode", "quick"));
        step("start optimization", job.get("ok"), error(job));
        Map<String, Object> status = finished(job);
        Object result = status.get("result");
        List<Object> plans = Py.truthy(result) && Py.truthy(Py.map(result).get("plans")) ? Py.list(Py.map(result).get("plans")) : new ArrayList<>();
        step("optimization finished in the background", "done".equals(status.get("state")) && plans.size() == 1,
                or(status.get("error"), status.get("state")));
        Map<String, Object> plan = plans.isEmpty() ? new LinkedHashMap<>() : Py.map(plans.get(0));
        Object summary = plan.get("summary");
        Object placements = plan.get("placements");
        step("plan passed the independent checks", plan.get("valid"), "cube "
                + Py.str(summary instanceof Map<?, ?> ? Py.map(summary).get("cube_utilization") : null) + ", "
                + (placements instanceof List<?> l ? l.size() : 0) + " units");
        Map<String, Object> project = Py.dict("name", "Self test", "units", units, "trucks", List.of(truck), "active_truck_id", "t1",
                "lines", lines, "settings", or(plan.get("settings"), new LinkedHashMap<>()), "plans", plans,
                "remaining", new ArrayList<>(), "import_info", null);
        String path = work.resolve("selftest.warehousecube").toString();
        Map<String, Object> saved = call("project_save", "project", project, "path", path);
        Map<String, Object> opened = call("project_open", "path", path);
        boolean reopened = Py.truthy(saved.get("saved")) && Py.truthy(opened.get("ok"));
        if (reopened) {
            List<Map<String, Object>> stored = Py.maps(Py.map(opened.get("project")).get("plans"));
            reopened = stored.size() == 1 && Py.truthy(stored.get(0).get("valid"));
        }
        step("save and reopen a project", reopened, error(opened));
        for (String method : List.of("export_pdf", "export_xlsx", "export_csv")) {
            Map<String, Object> r = call(method, "project", project, "plan_ids", null, "units", units, "images", new LinkedHashMap<>());
            step(method, large(r), error(r));
        }
        pallets(work, truck, units);
    }

    /** Packing status, pallets, consolidation and loading by pallet. */
    private void pallets(Path work, Map<String, Object> truck, Map<String, Object> units) throws IOException, InterruptedException {
        List<Object> lines = new ArrayList<>();
        List<Object> pallets = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            lines.add(Py.dict("length_cm", 60.0, "width_cm", 50.0, "height_cm", 30.0, "weight_kg", 12.0, "quantity", 12L,
                    "qty_packed", 12L, "max_load_kg", 200.0, "id", "w" + i, "sku", "W-" + i, "order_number", "SO-1"));
            pallets.add(Py.dict("label", String.format("PLT-%03d", i + 1), "packing_status", "packed", "max_top_load_kg", 400.0,
                    "contents", List.of(Py.dict("line_id", "w" + i, "count", i < 3 ? 12L : 4L))));
        }
        Map<String, Object> project = Py.dict("name", "Self test pallets", "trucks", List.of(truck), "active_truck_id", "t1",
                "lines", lines, "pallets", pallets, "pallet_settings", Py.dict("tare_kg", 22.0, "stack_mode", "double"),
                "load", Py.dict("mode", "by_packed"));

        Map<String, Object> state = call("wh_state", "project", project);
        merge(project, state);
        step("pallets: statuses and totals", Py.truthy(state.get("ok")) && Long.valueOf(48).equals(Py.map(state.get("totals")).get("on_pallets"))
                && Py.list(state.get("views")).size() == 6, error(state));

        Map<String, Object> st = job(project, "consolidate", Py.dict("labels", List.of("PLT-004", "PLT-005", "PLT-006"), "strategy", "min_pallets"));
        Map<String, Object> cons = Py.truthy(project.get("consolidations"))
                ? Py.maps(project.get("consolidations")).get(Py.list(project.get("consolidations")).size() - 1) : new LinkedHashMap<>();
        Object eliminated = cons.get("metrics") instanceof Map<?, ?> m ? m.get("eliminated") : null;
        step("consolidation proposed in the background", "done".equals(st.get("state")) && eliminated instanceof Number n && n.doubleValue() >= 1,
                or(st.get("error"), cons.get("statement")));
        Map<String, Object> done = new LinkedHashMap<>();
        for (Map<String, Object> action : List.of(Py.dict("type", "consolidation_decide", "id", cons.get("id"), "decision", "approve"),
                Py.dict("type", "transfer_done", "id", cons.get("id"), "all", true),
                Py.dict("type", "consolidation_confirm", "id", cons.get("id")))) {
            done = call("wh_apply", "project", project, "action", action);
            merge(project, done);
        }
        step("consolidation confirmed, every box accounted for", Py.truthy(done.get("ok"))
                && Long.valueOf(48).equals(Py.map(done.get("totals")).get("on_pallets"))
                && !Py.truthy(Py.map(done.get("results")).get("accounting")), error(done));

        st = job(project, "load_plan", new LinkedHashMap<>());
        Object pending = project.get("load") instanceof Map<?, ?> load ? load.get("pending") : null;
        Map<String, Object> waiting = Py.truthy(pending) ? Py.map(pending) : new LinkedHashMap<>();
        step("pallet loading plan made in the background", "done".equals(st.get("state"))
                && waiting.get("plan") instanceof Map<?, ?> p && Py.truthy(p.get("valid")), or(st.get("error"), waiting.get("statement")));
        done = call("wh_apply", "project", project, "action", Py.dict("type", "load_decide", "decision", "approve"));
        merge(project, done);
        Object first = null;
        Object approved = Py.map(project.get("load")).get("plan");
        if (Py.truthy(approved) && Py.truthy(Py.map(approved).get("units"))) {
            for (Map<String, Object> u : Py.maps(Py.map(approved).get("units"))) {
                if (Long.valueOf(1).equals(u.get("step"))) {
                    first = u.get("label");
                    break;
                }
            }
        }
        done = call("wh_apply", "project", project, "action", Py.dict("type", "confirm_load", "label", first));
        merge(project, done);
        step("plan approved and a pallet confirmed as loaded", Py.truthy(done.get("ok"))
                && Long.valueOf(1).equals(Py.map(done.get("totals")).get("pallets_loaded")), error(done));

        String path = work.resolve("selftest-pallets.warehousecube").toString();
        Map<String, Object> whole = new LinkedHashMap<>(project);
        whole.put("units", units);
        whole.put("plans", new ArrayList<>());
        whole.put("remaining", new ArrayList<>());
        Map<String, Object> saved = call("project_save", "project", whole, "path", path);
        Map<String, Object> opened = call("project_open", "path", path);
        boolean reopened = Py.truthy(saved.get("saved")) && Py.truthy(opened.get("ok"));
        if (reopened) {
            Map<String, Object> stored = Py.map(opened.get("project"));
            reopened = Py.list(stored.get("pallets")).size() == Py.list(project.get("pallets")).size()
                    && Py.truthy(Py.map(Py.map(Py.map(stored.get("load")).get("plan")).get("plan")).get("valid"));
        }
        step("save and reopen a project with pallets", reopened, error(opened));
        Map<String, Object> r = call("export_pallets_xlsx", "project", project, "units", units);
        step("export_pallets_xlsx", large(r), error(r));
    }

    private static void merge(Map<String, Object> project, Map<String, Object> answer) {
        if (Py.truthy(answer.get("project"))) {
            project.putAll(Py.map(answer.get("project")));
        }
    }

    private Map<String, Object> job(Map<String, Object> project, String kind, Map<String, Object> request) throws InterruptedException {
        Map<String, Object> started = call("wh_job_start", "kind", kind, "project", project, "request", request);
        Map<String, Object> st = finished(started);
        if (Py.truthy(st.get("result"))) {
            merge(project, Py.map(st.get("result")));
        }
        return st;
    }
}
