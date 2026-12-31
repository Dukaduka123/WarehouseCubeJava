import SwiftUI
import WarehouseCubeKit

/// What is built into the body of a truck: the kind of each structure, where it is, how large, and
/// whether freight may stand on it.
struct TruckStructuresCard: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject private var form: TruckEditorForm

    init(form: TruckEditorForm) {
        self.form = form
    }

    private struct Item: Identifiable {
        let id: Int
        let structure: PyDict
    }

    var body: some View {
        let kinds: JList<TruckModel.Choice> = calm(JList<TruckModel.Choice>()) { try TruckModel.structureKinds(app.state.boot) }
        let items: [Item] = zip(form.structureIds, form.structures.a).map { Item(id: $0.0, structure: $0.1) }
        Card("Built into the body") {
            TruckNote("Freight is never placed inside these.")
            if items.isEmpty {
                Text(TruckLogic.NO_STRUCTURES)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            ForEach(items) { item in
                TruckStructureRow(form: form, id: item.id, structure: item.structure, kinds: kinds)
            }
            Menu {
                ForEach(kinds.a, id: \.value) { k in
                    Button(k.label) { form.addStructure(k.value) }
                }
            } label: {
                Label("Add a structure", systemImage: "plus")
                    .frame(minHeight: TruckSize.touch)
            }
            .fixedSize()
        }
    }
}

struct TruckStructureRow: View {
    let form: TruckEditorForm
    let id: Int
    let structure: PyDict
    let kinds: JList<TruckModel.Choice>

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            head
            name
            TileGrid(130) {
                ForEach(TruckLogic.STRUCTURE_FIELDS.a, id: \.key) { field in
                    number(field)
                }
            }
            if TruckLogic.showsLoadControls(structure) {
                Toggle("Freight may stand on it", isOn: truckBinding(Docs.bool(structure, "bears_load")) { on in
                    form.patchStructure(id, TruckModel.bearsPatch(structure, on))
                })
                .font(.subheadline)
            }
            if TruckLogic.showsLoadLimit(structure) {
                number(TruckLogic.STRUCTURE_LOAD)
                Toggle("It is part of the floor", isOn: truckBinding(Docs.bool(structure, "is_floor")) { on in
                    form.patchStructure(id, Docs.of("is_floor", on))
                })
                .font(.subheadline)
            }
        }
        .padding(12)
        .background(Color.page, in: RoundedRectangle(cornerRadius: 10))
    }

    private var info: Structures.Kind? {
        return TruckModel.kindInfo(Docs.str(structure, "kind"))
    }

    private var head: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                TruckChoicePicker(title: "Kind", choices: choices, chosen: Docs.str(structure, "kind", "")) { kind in
                    form.patchStructure(id, TruckModel.kindPatch(structure, kind))
                }
                Spacer(minLength: 0)
                Button(role: .destructive) {
                    form.removeStructure(id)
                } label: {
                    Image(systemName: "trash")
                        .frame(minWidth: TruckSize.touch, minHeight: TruckSize.touch)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
                .accessibilityLabel("Remove this structure")
            }
            if let note = info?.note, !note.isEmpty {
                TruckNote(note)
            }
        }
    }

    /// The kinds on offer; a kind nobody knows stays as it is until another is chosen.
    private var choices: JList<TruckModel.Choice> {
        let now: String = Docs.str(structure, "kind", "")
        if kinds.a.contains(where: { $0.value == now }) {
            return kinds
        }
        return Docs.append(kinds, TruckModel.Choice(now, now.isEmpty ? "Choose…" : now))
    }

    private var name: some View {
        Labeled("Name (optional)") {
            TextField(info?.label ?? "", text: nameText)
                .textFieldStyle(.roundedBorder)
                .submitLabel(.done)
                .accessibilityLabel("Name (optional)")
        }
    }

    private var nameText: Binding<String> {
        Binding<String>(get: { stored }, set: { next in
            if next != stored {
                form.patchStructure(id, Docs.of("name", next))
            }
        })
    }

    /// The name as the draft has it now, not as it was when the row was drawn.
    private var stored: String {
        guard let i = form.structureIds.firstIndex(of: id), i < form.structures.size() else {
            return ""
        }
        return Docs.str(form.structures.get(i), "name", "")
    }

    private func number(_ field: TruckLogic.NumberField) -> some View {
        TruckNumberField(field, TruckLogic.fieldValue(field, structure)) { v in
            form.patchStructure(id, TruckLogic.fieldPatch(field, v))
        }
    }
}
