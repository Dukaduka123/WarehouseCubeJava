import Foundation

/**
 * The one door to the backend: `call(method, params)`, and every method of the contract
 * by name.
 *
 * A call is made off the interface thread, one at a time and in the order asked. Its answer
 * arrives on the interface thread as a `Promise`: the answer document when the backend
 * said `ok`, an `ApiError` whose message is for the user when it did not.
 */
public final class UiApi {
    private let backend: Backend
    private let home: Loop

    public init(_ backend: Backend, _ loop: Loop) {
        self.backend = backend
        home = loop
    }

    public func loop() -> Loop {
        return home
    }

    // PORT: `Backend.call` cannot throw in Swift. What can still fail here is reading its answer.
    /** Call a method of the contract with a parameter document (null: no parameters). */
    public func call(_ method: String, _ params: PyDict?) -> Promise<PyDict> {
        let out = Promise<PyDict>(home)
        let sent: PyDict = params ?? PyDict()
        let backend: Backend = self.backend
        home.background {
            let answer: Any?
            do {
                answer = try Js.parse(backend.call(method, Js.stringify(sent)))
            } catch {
                out.reject(ApiError(method, "The application did not answer (" + method + "): " + UiApi.errorText(error)))
                return
            }
            guard let a = answer as? PyDict else {
                out.reject(ApiError(method, "The backend gave no usable answer (" + method + ")."))
                return
            }
            if let ok = a.get("ok") as? Bool, !ok {
                let said: String = (a.get("error") as? String) ?? ""
                out.reject(ApiError(method, said.isEmpty ? "Something went wrong." : said))
                return
            }
            out.resolve(a)
        }
        return out
    }

    /** The message of a failure, for the user. */
    public static func errorText(_ e: Error) -> String {
        return jMessage(e) ?? String(describing: e)
    }

    /** The bytes of a file as base64, for `import_open` and `project_open_bytes`. */
    public static func bytesToBase64(_ bytes: [UInt8]) -> String {
        return Data(bytes).base64EncodedString()
    }

    /** The content of a file as base64. The file is read off the interface thread. */
    public func fileToBase64(_ file: FileRef) -> Promise<String> {
        let out = Promise<String>(home)
        home.background {
            do {
                out.resolve(UiApi.bytesToBase64(try file.read()))
            } catch {
                out.reject(error)
            }
        }
        return out
    }

    /** The project as the warehouse methods need it: without the box-level plans, which are large and play no part. */
    public static func whProject(_ project: PyDict) -> PyDict {
        return Docs.without(project, "plans", "remaining")
    }

    // ------------------------------------------------------------------ every method of the contract

    public func bootstrap() -> Promise<PyDict> {
        return call("bootstrap", Docs.of())
    }

    public func setPrefs(_ prefs: PyDict) -> Promise<PyDict> {
        return call("set_prefs", Docs.of("prefs", prefs))
    }

    public func setDirty(_ dirty: Bool) -> Promise<PyDict> {
        return call("set_dirty", Docs.of("dirty", dirty))
    }

    public func saveCustomTruck(_ label: String, _ truck: PyDict, _ key: String?) -> Promise<PyDict> {
        return call("save_custom_truck", Docs.of("label", label, "truck", truck, "key", key))
    }

    public func deleteCustomTruck(_ key: String?) -> Promise<PyDict> {
        return call("delete_custom_truck", Docs.of("key", key))
    }

    public func checkTruck(_ truck: PyDict) -> Promise<PyDict> {
        return call("check_truck", Docs.of("truck", truck))
    }

    public func importOpen(_ filename: String, _ dataB64: String) -> Promise<PyDict> {
        return call("import_open", Docs.of("filename", filename, "data_b64", dataB64))
    }

    /** `options`: token, and optionally sheet, mapping, length_unit, weight_unit, overrides. */
    public func importPreview(_ options: PyDict) -> Promise<PyDict> {
        return call("import_preview", options)
    }

    /** `options`: as for `importPreview`, with skip_invalid. */
    public func importCommit(_ options: PyDict) -> Promise<PyDict> {
        return call("import_commit", options)
    }

    /** `units`: "imperial" or "metric"; `format`: "xlsx" or "csv". */
    public func template(_ units: String, _ format: String) -> Promise<PyDict> {
        return call("template", Docs.of("units", units, "format", format))
    }

    public func checkLines(_ lines: JList<PyDict>) -> Promise<PyDict> {
        return call("check_lines", Docs.of("lines", lines))
    }

    public func inputHash(_ trucks: JList<PyDict>, _ lines: JList<PyDict>, _ settings: PyDict?) -> Promise<PyDict> {
        return call("input_hash", Docs.of("trucks", trucks, "lines", lines, "settings", settings))
    }

    /** `keep`: null, or `{plan, steps}` to keep those steps of a plan where they are. */
    public func optimizeStart(_ trucks: JList<PyDict>, _ lines: JList<PyDict>,
                              _ settings: PyDict?, _ keep: PyDict?) -> Promise<PyDict> {
        return call("optimize_start", Docs.of("trucks", trucks, "lines", lines, "settings", settings, "keep", keep))
    }

    public func jobStatus(_ jobId: String) -> Promise<PyDict> {
        return call("job_status", Docs.of("job_id", jobId))
    }

    public func jobCancel(_ jobId: String) -> Promise<PyDict> {
        return call("job_cancel", Docs.of("job_id", jobId))
    }

    public func planCheck(_ plan: PyDict) -> Promise<PyDict> {
        return call("plan_check", Docs.of("plan", plan))
    }

    public func planOrientations(_ plan: PyDict, _ line: Int) -> Promise<PyDict> {
        return call("plan_orientations", Docs.of("plan", plan, "line", line))
    }

    public func projectSave(_ project: PyDict, _ path: String?) -> Promise<PyDict> {
        return call("project_save", Docs.of("project", project, "path", path))
    }

    public func projectOpen(_ path: String?) -> Promise<PyDict> {
        return call("project_open", Docs.of("path", path))
    }

    public func projectOpenBytes(_ filename: String, _ dataB64: String) -> Promise<PyDict> {
        return call("project_open_bytes", Docs.of("filename", filename, "data_b64", dataB64))
    }

    public func recentRemove(_ path: String?) -> Promise<PyDict> {
        return call("recent_remove", Docs.of("path", path))
    }

    /** `args`: project, plan_ids (null: all), units, and optionally images by plan id. */
    public func exportPdf(_ args: PyDict) -> Promise<PyDict> {
        return call("export_pdf", args)
    }

    public func exportXlsx(_ args: PyDict) -> Promise<PyDict> {
        return call("export_xlsx", Docs.of("project", args.get("project"), "plan_ids", args.get("plan_ids"), "units", args.get("units")))
    }

    public func exportCsv(_ args: PyDict) -> Promise<PyDict> {
        return call("export_csv", Docs.of("project", args.get("project"), "plan_ids", args.get("plan_ids"), "units", args.get("units")))
    }

    public func exportPng(_ image: String, _ suggestedName: String) -> Promise<PyDict> {
        return call("export_png", Docs.of("image", image, "suggested_name", suggestedName))
    }

    public func printHtml(_ args: PyDict) -> Promise<PyDict> {
        return call("print_html", args)
    }

    // packing status, pallets, consolidation and pallet loading: the backend owns the rules

    /** `project`: see `whProject`. */
    public func whState(_ project: PyDict) -> Promise<PyDict> {
        return call("wh_state", Docs.of("project", project))
    }

    public func whApply(_ project: PyDict, _ action: PyDict) -> Promise<PyDict> {
        return call("wh_apply", Docs.of("project", project, "action", action))
    }

    /** `mode`: "replace" or "update". */
    public func whImport(_ project: PyDict, _ lines: JList<PyDict>, _ pallets: JList<PyDict>, _ mode: String) -> Promise<PyDict> {
        return call("wh_import", Docs.of("project", project, "lines", lines, "pallets", pallets, "mode", mode))
    }

    /** `kind`: "load_plan" or "consolidate". */
    public func whJobStart(_ kind: String, _ project: PyDict, _ request: PyDict?) -> Promise<PyDict> {
        return call("wh_job_start", Docs.of("kind", kind, "project", project, "request", request ?? PyDict()))
    }

    public func exportPalletsXlsx(_ project: PyDict, _ units: PyDict?) -> Promise<PyDict> {
        return call("export_pallets_xlsx", Docs.of("project", project, "units", units))
    }

    /** `what`: "labels", "loading" or "transfers"; `extra`: optionally labels (a list) and id. */
    public func printPallets(_ project: PyDict, _ what: String, _ units: PyDict?, _ extra: PyDict?) -> Promise<PyDict> {
        return call("print_pallets", Docs.merge(Docs.of("project", project, "what", what, "units", units), extra))
    }
}
