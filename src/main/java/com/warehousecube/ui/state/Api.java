package com.warehousecube.ui.state;

import com.warehousecube.app.Backend;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * The one door to the backend: {@code call(method, params)}, and every method of the contract
 * by name.
 *
 * <p>A call is made off the interface thread, one at a time and in the order asked. Its answer
 * arrives on the interface thread as a {@link Promise}: the answer document when the backend
 * said {@code ok}, an {@link ApiError} whose message is for the user when it did not.
 */
public final class Api {
    private final Backend backend;
    private final Loop loop;

    public Api(Backend backend, Loop loop) {
        this.backend = backend;
        this.loop = loop;
    }

    public Loop loop() {
        return loop;
    }

    /** Call a method of the contract with a parameter document (null: no parameters). */
    public Promise<Map<String, Object>> call(String method, Map<String, Object> params) {
        Promise<Map<String, Object>> out = new Promise<>(loop);
        Map<String, Object> sent = params == null ? Docs.of() : params;
        loop.background(() -> {
            Object answer;
            try {
                answer = Js.parse(backend.call(method, Js.stringify(sent)));
            } catch (Throwable e) {
                String why = e.getMessage() != null ? e.getMessage() : e.toString();
                out.reject(new ApiError(method, "The application did not answer (" + method + "): " + why));
                return;
            }
            if (!(answer instanceof Map<?, ?>)) {
                out.reject(new ApiError(method, "The backend gave no usable answer (" + method + ")."));
                return;
            }
            Map<String, Object> a = Docs.map(answer);
            if (Boolean.FALSE.equals(a.get("ok"))) {
                Object error = a.get("error");
                out.reject(new ApiError(method, error instanceof String s && !s.isEmpty() ? s : "Something went wrong."));
                return;
            }
            out.resolve(a);
        });
        return out;
    }

    /** The message of a failure, for the user. */
    public static String errorText(Throwable e) {
        return e.getMessage() != null ? e.getMessage() : e.toString();
    }

    /** The bytes of a file as base64, for {@code import_open} and {@code project_open_bytes}. */
    public static String bytesToBase64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    /** The content of a file as base64. The file is read off the interface thread. */
    public Promise<String> fileToBase64(FileRef file) {
        Promise<String> out = new Promise<>(loop);
        loop.background(() -> {
            try {
                out.resolve(bytesToBase64(file.read()));
            } catch (Throwable e) {
                out.reject(e);
            }
        });
        return out;
    }

    /** The project as the warehouse methods need it: without the box-level plans, which are large and play no part. */
    public static Map<String, Object> whProject(Map<String, Object> project) {
        return Docs.without(project, "plans", "remaining");
    }

    // ------------------------------------------------------------------ every method of the contract

    public Promise<Map<String, Object>> bootstrap() {
        return call("bootstrap", Docs.of());
    }

    public Promise<Map<String, Object>> setPrefs(Map<String, Object> prefs) {
        return call("set_prefs", Docs.of("prefs", prefs));
    }

    public Promise<Map<String, Object>> setDirty(boolean dirty) {
        return call("set_dirty", Docs.of("dirty", dirty));
    }

    public Promise<Map<String, Object>> saveCustomTruck(String label, Map<String, Object> truck, String key) {
        return call("save_custom_truck", Docs.of("label", label, "truck", truck, "key", key));
    }

    public Promise<Map<String, Object>> deleteCustomTruck(String key) {
        return call("delete_custom_truck", Docs.of("key", key));
    }

    public Promise<Map<String, Object>> checkTruck(Map<String, Object> truck) {
        return call("check_truck", Docs.of("truck", truck));
    }

    public Promise<Map<String, Object>> importOpen(String filename, String dataB64) {
        return call("import_open", Docs.of("filename", filename, "data_b64", dataB64));
    }

    /** {@code options}: token, and optionally sheet, mapping, length_unit, weight_unit, overrides. */
    public Promise<Map<String, Object>> importPreview(Map<String, Object> options) {
        return call("import_preview", options);
    }

    /** {@code options}: as for {@link #importPreview}, with skip_invalid. */
    public Promise<Map<String, Object>> importCommit(Map<String, Object> options) {
        return call("import_commit", options);
    }

    /** {@code units}: "imperial" or "metric"; {@code format}: "xlsx" or "csv". */
    public Promise<Map<String, Object>> template(String units, String format) {
        return call("template", Docs.of("units", units, "format", format));
    }

    public Promise<Map<String, Object>> checkLines(List<Map<String, Object>> lines) {
        return call("check_lines", Docs.of("lines", lines));
    }

    public Promise<Map<String, Object>> inputHash(List<Map<String, Object>> trucks, List<Map<String, Object>> lines, Map<String, Object> settings) {
        return call("input_hash", Docs.of("trucks", trucks, "lines", lines, "settings", settings));
    }

    /** {@code keep}: null, or {@code {plan, steps}} to keep those steps of a plan where they are. */
    public Promise<Map<String, Object>> optimizeStart(List<Map<String, Object>> trucks, List<Map<String, Object>> lines,
            Map<String, Object> settings, Map<String, Object> keep) {
        return call("optimize_start", Docs.of("trucks", trucks, "lines", lines, "settings", settings, "keep", keep));
    }

    public Promise<Map<String, Object>> jobStatus(String jobId) {
        return call("job_status", Docs.of("job_id", jobId));
    }

    public Promise<Map<String, Object>> jobCancel(String jobId) {
        return call("job_cancel", Docs.of("job_id", jobId));
    }

    public Promise<Map<String, Object>> planCheck(Map<String, Object> plan) {
        return call("plan_check", Docs.of("plan", plan));
    }

    public Promise<Map<String, Object>> planOrientations(Map<String, Object> plan, long line) {
        return call("plan_orientations", Docs.of("plan", plan, "line", line));
    }

    public Promise<Map<String, Object>> projectSave(Map<String, Object> project, String path) {
        return call("project_save", Docs.of("project", project, "path", path));
    }

    public Promise<Map<String, Object>> projectOpen(String path) {
        return call("project_open", Docs.of("path", path));
    }

    public Promise<Map<String, Object>> projectOpenBytes(String filename, String dataB64) {
        return call("project_open_bytes", Docs.of("filename", filename, "data_b64", dataB64));
    }

    public Promise<Map<String, Object>> recentRemove(String path) {
        return call("recent_remove", Docs.of("path", path));
    }

    /** {@code args}: project, plan_ids (null: all), units, and optionally images by plan id. */
    public Promise<Map<String, Object>> exportPdf(Map<String, Object> args) {
        return call("export_pdf", args);
    }

    public Promise<Map<String, Object>> exportXlsx(Map<String, Object> args) {
        return call("export_xlsx", Docs.of("project", args.get("project"), "plan_ids", args.get("plan_ids"), "units", args.get("units")));
    }

    public Promise<Map<String, Object>> exportCsv(Map<String, Object> args) {
        return call("export_csv", Docs.of("project", args.get("project"), "plan_ids", args.get("plan_ids"), "units", args.get("units")));
    }

    public Promise<Map<String, Object>> exportPng(String image, String suggestedName) {
        return call("export_png", Docs.of("image", image, "suggested_name", suggestedName));
    }

    public Promise<Map<String, Object>> printHtml(Map<String, Object> args) {
        return call("print_html", args);
    }

    // packing status, pallets, consolidation and pallet loading: the backend owns the rules

    /** {@code project}: see {@link #whProject}. */
    public Promise<Map<String, Object>> whState(Map<String, Object> project) {
        return call("wh_state", Docs.of("project", project));
    }

    public Promise<Map<String, Object>> whApply(Map<String, Object> project, Map<String, Object> action) {
        return call("wh_apply", Docs.of("project", project, "action", action));
    }

    /** {@code mode}: "replace" or "update". */
    public Promise<Map<String, Object>> whImport(Map<String, Object> project, List<Map<String, Object>> lines, List<Map<String, Object>> pallets, String mode) {
        return call("wh_import", Docs.of("project", project, "lines", lines, "pallets", pallets, "mode", mode));
    }

    /** {@code kind}: "load_plan" or "consolidate". */
    public Promise<Map<String, Object>> whJobStart(String kind, Map<String, Object> project, Map<String, Object> request) {
        return call("wh_job_start", Docs.of("kind", kind, "project", project, "request", request == null ? Docs.of() : request));
    }

    public Promise<Map<String, Object>> exportPalletsXlsx(Map<String, Object> project, Map<String, Object> units) {
        return call("export_pallets_xlsx", Docs.of("project", project, "units", units));
    }

    /** {@code what}: "labels", "loading" or "transfers"; {@code extra}: optionally labels (a list) and id. */
    public Promise<Map<String, Object>> printPallets(Map<String, Object> project, String what, Map<String, Object> units, Map<String, Object> extra) {
        return call("print_pallets", Docs.merge(Docs.of("project", project, "what", what, "units", units), extra));
    }
}
