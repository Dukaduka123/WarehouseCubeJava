import SwiftUI
import WarehouseCubeKit

/// The truck being edited. It is a draft: nothing reaches the project until the truck is saved. The
/// backend checks the draft a moment after each change; only its latest answer counts.
final class TruckEditorForm: ObservableObject {
    @Published private(set) var draft: PyDict? = nil
    @Published private(set) var problems: JList<PyDict> = JList<PyDict>()
    @Published private(set) var volume: Double? = nil
    @Published private(set) var checked: Bool = false
    /// The user changed something.
    @Published private(set) var changed: Bool = false
    /// One number for each structure, which stays with it when others are removed.
    @Published private(set) var structureIds: [Int] = []

    private(set) var isNew: Bool = false
    private(set) var title: String = ""
    private var store: Store? = nil
    private var nextId: Int = 0
    private var run: Int = 0
    private var timer: LoopCancel? = nil
    private var closed: Bool = false

    /// Begin with the truck the state names; does nothing when it has begun.
    func begin(_ store: Store) {
        closed = false
        if draft != nil {
            return
        }
        self.store = store
        let s: AppState = store.get()
        let trucks: JList<PyDict> = truckMaps(s.project, "trucks")
        isNew = TruckLogic.isNewTruck(s.editTruckId)
        title = TruckModel.editorTitle(isNew, Docs.byKey(trucks, "id", s.editTruckId))
        let first: PyDict = calm(PyDict()) { try TruckLogic.firstDraft(s.editTruckId, trucks) }
        draft = first
        structureIds = truckMaps(first, "structures").a.map { _ in newId() }
        check()
    }

    func close() {
        closed = true
        run += 1
        timer?.cancel()
    }

    private func newId() -> Int {
        nextId += 1
        return nextId
    }

    // ---- changes

    func patch(_ p: PyDict) {
        draft = Docs.merge(draft, p)
        changed = true
        check()
    }

    var structures: JList<PyDict> {
        return truckMaps(draft, "structures")
    }

    func addStructure(_ kind: String) {
        structureIds.append(newId())
        patch(Docs.of("structures", Docs.append(structures, TruckModel.newStructure(kind))))
    }

    func patchStructure(_ id: Int, _ p: PyDict) {
        if let i = structureIds.firstIndex(of: id) {
            patch(Docs.of("structures", TruckModel.patchStructure(structures, i, p)))
        }
    }

    func removeStructure(_ id: Int) {
        if let i = structureIds.firstIndex(of: id) {
            structureIds.remove(at: i)
            patch(Docs.of("structures", TruckModel.removeStructure(structures, i)))
        }
    }

    // ---- the check

    private func check() {
        run += 1
        let mine: Int = run
        timer?.cancel()
        guard let home = store, let asked = draft, !closed else {
            return
        }
        timer = home.loop().later(TruckLogic.CHECK_DELAY_MS) { [weak self] in
            self?.ask(home, asked, mine)
        }
    }

    private func ask(_ home: Store, _ asked: PyDict, _ mine: Int) {
        home.api().checkTruck(asked).thenRun { [weak self] (r: PyDict) throws -> Void in
            guard let me = self, mine == me.run else {
                return
            }
            me.problems = try TruckModel.problemsOf(r)
            me.volume = Docs.num(r, "usable_volume_m3")
            me.checked = true
        }.rescue { [weak self] (e: Error) throws -> Void in
            guard let me = self, mine == me.run else {
                return
            }
            me.problems = TruckLogic.failedCheck(UiApi.errorText(e))
            me.checked = true
        }
    }
}

/// The form for every field of one truck.
struct TruckEditorDialog: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var form = TruckEditorForm()

    var body: some View {
        NavigationStack {
            Group {
                if let draft = form.draft {
                    Page { fields(draft) }
                        .scrollDismissesKeyboard(.interactively)
                        .safeAreaInset(edge: .bottom, spacing: 0) { status }
                } else {
                    Color.page
                }
            }
            .navigationTitle(form.title)
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { app.store.openDialog(nil) }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(TruckLogic.saveText(form.isNew)) { save() }
                        .disabled(!canSave)
                }
            }
        }
        .interactiveDismissDisabled(form.changed)
        .onAppear { form.begin(app.store) }
        .onDisappear { form.close() }
    }

    // ---- what it does

    private var nameProblem: String? {
        guard let draft = form.draft else {
            return nil
        }
        return TruckModel.nameProblem(draft, truckMaps(app.state.project, "trucks"))
    }

    private var canSave: Bool {
        return form.draft != nil && TruckModel.canSave(form.checked, form.problems, nameProblem)
    }

    private func save() {
        guard let draft = form.draft else {
            return
        }
        let truck: PyDict = TruckModel.trimmed(draft)
        do {
            if form.isNew {
                try app.store.addTruck(truck, Docs.str(truck, "name"), nil)
            } else {
                app.store.updateTruck(truck)
            }
            app.store.openDialog(nil)
        } catch {
            _ = app.store.toasts().error("The truck could not be saved", UiApi.errorText(error))
        }
    }

    private func saveForLater() {
        if let draft = form.draft {
            let truck: PyDict = TruckModel.trimmed(draft)
            app.store.saveCustomTruck(truck, Docs.str(truck, "name", ""), nil)
        }
    }

    // ---- the form

    @ViewBuilder private func fields(_ draft: PyDict) -> some View {
        let errors: JMap<String, String> = TruckModel.fieldErrors(form.problems)
        TruckNote(TruckModel.editorDescription(app.lengthUnit, app.weightUnit))
        name(draft)
        Card("Loading space") {
            numbers(TruckLogic.SPACE_FIELDS, draft, errors, 160)
        }
        Card("Axles and supports") {
            TruckNote("Optional. Used to estimate how the weight is shared between the front and the rear.")
            numbers(TruckLogic.AXLE_FIELDS, draft, errors, 220)
        }
        TruckStructuresCard(form: form)
        Card("Note") {
            TextField("Note", text: text("note"), axis: .vertical)
                .textFieldStyle(.roundedBorder)
                .lineLimit(2...6)
        }
        if !form.problems.isEmpty() {
            Callout(.DANGER, TruckLogic.TRUCK_PROBLEMS_TITLE, TruckLogic.messages(form.problems).a)
        }
        TruckWideButton(title: "Save for future use", symbol: "bookmark") { saveForLater() }
            .disabled(!canSave)
    }

    private func text(_ key: String) -> Binding<String> {
        Binding<String>(get: { Docs.str(form.draft, key, "") }, set: { next in
            if next != Docs.str(form.draft, key, "") {
                form.patch(Docs.of(key, next))
            }
        })
    }

    private func name(_ draft: PyDict) -> some View {
        Card {
            Labeled("Name", problem: nameProblem) {
                TextField("Name", text: text("name"))
                    .textFieldStyle(.roundedBorder)
                    .submitLabel(.done)
            }
            Toggle(isOn: truckBinding(Docs.bool(draft, "verified")) { on in form.patch(Docs.of("verified", on)) }) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Verified dimensions")
                        .font(.subheadline)
                    TruckNote("(measured on this equipment)")
                }
            }
            if TruckLogic.showsPresetWarning(draft) {
                Callout(.WARNING, "", [TruckModel.UNVERIFIED_TEXT + "."])
            }
        }
    }

    private func numbers(_ list: JList<TruckLogic.NumberField>, _ draft: PyDict, _ errors: JMap<String, String>, _ minimum: CGFloat) -> some View {
        TileGrid(minimum) {
            ForEach(list.a, id: \.key) { field in
                TruckNumberField(field, TruckLogic.fieldValue(field, draft), error: errors.get(field.key)) { v in
                    form.patch(TruckLogic.fieldPatch(field, v))
                }
            }
        }
    }

    /// Always in view: the usable volume, or the first thing that keeps the truck from being saved.
    @ViewBuilder private var status: some View {
        if let words = nameProblem ?? firstProblem {
            bar(Label(words, systemImage: Tone.DANGER.symbol).foregroundStyle(Tone.DANGER.color))
        } else if let volume = TruckLogic.editorVolumeText(form.volume, form.problems, app.lengthUnit) {
            bar(Text(volume).monospacedDigit().foregroundStyle(.secondary))
        }
    }

    private var firstProblem: String? {
        return TruckLogic.messages(form.problems).a.first { !$0.isEmpty }
    }

    private func bar<Words: View>(_ words: Words) -> some View {
        VStack(spacing: 0) {
            Divider()
            words
                .font(.caption)
                .lineLimit(2)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
        }
        .background(.bar)
    }
}
