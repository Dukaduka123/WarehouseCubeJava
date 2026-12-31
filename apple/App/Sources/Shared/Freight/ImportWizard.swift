import Foundation
import SwiftUI
import WarehouseCubeKit

/// A row of the file in the preview.
struct ImportRow: Identifiable {
    let id: Int
    let doc: PyDict

    var number: Int {
        return Docs.integer(doc, "row", 0)
    }

    var status: String {
        return Docs.str(doc, "status", "ok")
    }
}

/// The work on one file: reading it, reading it again with other choices, and taking it into the
/// project. (Java: `ImportDialog.Wizard`.) Main thread only.
final class ImportWizard: ObservableObject {
    @Published private(set) var file: FileRef?
    @Published private(set) var preview: PyDict?
    @Published private(set) var error: String?
    @Published private(set) var loading = true
    @Published private(set) var committing = false
    @Published private(set) var rows: [ImportRow] = []
    @Published var skipInvalid = false
    /// Add to the freight that is there (true) or replace it (false); nil until the user chose.
    @Published var append: Bool?
    @Published var onlyProblems = false {
        didSet { collectRows() }
    }

    private var choices = ImportModel.Choices()
    private var store: Store?
    private var key: String?
    /// Counts the files and the questions, to drop answers that were overtaken.
    private var fileRun = 0
    private var run = 0

    /// A file to import. The same file again leaves the work on it as it is.
    func take(_ next: FileRef?, _ store: Store) {
        guard let given = next, given !== file else {
            return
        }
        let nextKey: String = ImportWizard.keyOf(given)
        if file != nil && key == nextKey {
            return
        }
        self.store = store
        key = nextKey
        start(given, store)
    }

    private static func keyOf(_ file: FileRef) -> String {
        var size: Int? = file.bytes?.count
        var changed: Int?
        if let path = file.path, let about = try? FileManager.default.attributesOfItem(atPath: path) {
            size = (about[.size] as? NSNumber)?.intValue
            changed = (about[.modificationDate] as? Date).map { Int($0.timeIntervalSince1970 * 1000) }
        }
        return FreightLogic.fileKey(file.name, size, changed)
    }

    private func start(_ given: FileRef, _ store: Store) {
        fileRun += 1
        run += 1
        let mine: Int = fileRun
        file = given
        preview = nil
        error = nil
        loading = true
        committing = false
        skipInvalid = false
        append = nil
        onlyProblems = false
        choices = ImportModel.Choices()
        let api: UiApi = store.api()
        let name: String = given.name
        let opened: Promise<PyDict> = api.fileToBase64(given).thenAsync { (data: String) throws -> Promise<PyDict> in
            return api.importOpen(name, data)
        }
        opened.thenRun { [weak self] (p: PyDict) throws -> Void in
            guard let self = self, mine == self.fileRun else { return }
            self.arrived(p)
        }.rescue { [weak self] (e: Error) throws -> Void in
            guard let self = self, mine == self.fileRun else { return }
            self.failed(e)
        }
    }

    private func arrived(_ p: PyDict) {
        preview = p
        loading = false
        collectRows()
    }

    private func failed(_ e: Error) {
        error = UiApi.errorText(e)
        loading = false
    }

    private func collectRows() {
        let shown: JList<PyDict> = calm(JList<PyDict>()) { try ImportModel.rows(preview, onlyProblems) }
        rows = shown.a.enumerated().map { ImportRow(id: $0.offset, doc: $0.element) }
    }

    // ------------------------------------------------------------------ choices

    /// Change the choices and have the file read again with them.
    private func refresh(_ change: (ImportModel.Choices) throws -> Void) {
        guard let p = preview, let store = store, !committing else {
            return
        }
        do {
            try change(choices)
        } catch {
            self.error = UiApi.errorText(error)
            return
        }
        run += 1
        let mine: Int = run
        loading = true
        error = nil
        let asked: Promise<PyDict> = store.api().importPreview(ImportModel.options(Docs.str(p, "token", ""), choices))
        asked.thenRun { [weak self] (next: PyDict) throws -> Void in
            guard let self = self, mine == self.run else { return }
            self.arrived(next)
        }.rescue { [weak self] (e: Error) throws -> Void in
            guard let self = self, mine == self.run else { return }
            self.failed(e)
        }
    }

    func chooseSheet(_ sheet: String) {
        refresh { c in ImportModel.chooseSheet(c, sheet) }
    }

    /// The empty choice of a unit says that none is chosen yet: it changes nothing.
    func chooseLength(_ unit: String) {
        if !unit.isEmpty {
            refresh { c in c.lengthUnit = unit }
        }
    }

    func chooseWeight(_ unit: String) {
        if !unit.isEmpty {
            refresh { c in c.weightUnit = unit }
        }
    }

    func chooseColumn(_ field: String, _ column: String) {
        let p: PyDict? = preview
        refresh { c in try ImportModel.chooseColumn(c, p, field, column) }
    }

    func correct(_ row: Int, _ field: String, _ text: String) {
        refresh { c in try ImportModel.`override`(c, row, field, text) }
    }

    // ------------------------------------------------------------------ into the project

    func commit() {
        guard let p = preview, let store = store, !committing else {
            return
        }
        committing = true
        error = nil
        let mine: Int = fileRun
        let adding: Bool? = append
        let options: PyDict = FreightLogic.commitOptions(Docs.str(p, "token", ""), choices, skipInvalid)
        let done: Promise<Void> = store.api().importCommit(options).thenAsync { (r: PyDict) throws -> Promise<Void> in
            return try ImportWizard.bring(r, adding, store)
        }
        done.thenRun { [weak self] (_: Void) throws -> Void in
            self?.finished(mine, nil)
        }.rescue { [weak self] (e: Error) throws -> Void in
            self?.finished(mine, e)
        }
    }

    private func finished(_ mine: Int, _ problem: Error?) {
        if mine != fileRun {
            return
        }
        committing = false
        if let e = problem {
            error = UiApi.errorText(e)
        } else {
            close()
        }
    }

    /// Put what was read into the project.
    private static func bring(_ r: PyDict, _ append: Bool?, _ store: Store) throws -> Promise<Void> {
        let project: PyDict = store.get().project
        let current: JList<PyDict> = try Docs.maps(project, "lines")
        let lines: JList<PyDict> = try Docs.maps(r, "lines")
        let info: PyDict? = try Docs.map(r, "import_info")
        let skipped: String? = try ImportModel.skippedText(try Docs.list(r, "skipped_rows"))
        if try ImportModel.isWarehouse(r, project) {
            // packing progress and pallet labels: the backend merges them, so that no box is assigned twice
            let pallets: JList<PyDict> = try Docs.maps(r, "pallets")
            let mode: String = ImportModel.mode(append, current.size())
            let merged: Promise<String> = store.importWarehouse(lines, pallets, mode, info)
            return merged.thenRun { (message: String) throws -> Void in
                store.toasts().success(message, skipped)
                for note in try FreightLogic.importNotes(r) {
                    store.toasts().info(note)
                }
            }
        }
        store.setLines(ImportModel.merged(append, current, lines), info)
        store.toasts().success(ImportModel.importedText(lines), skipped)
        return Promise<Void>.resolved(store.loop(), ())
    }

    func close() {
        store?.openDialog(nil, nil as FileRef?)
    }
}
