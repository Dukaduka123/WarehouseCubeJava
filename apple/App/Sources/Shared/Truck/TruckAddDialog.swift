import SwiftUI
import WarehouseCubeKit

/// Adding a truck: the saved trucks, the standard equipment, and the way to a truck of one's own.
struct AddTruckDialog: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        NavigationStack {
            Page {
                Text("Pick the equipment you are loading. Every value can be changed afterwards.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                TruckWideButton(title: "Custom truck: enter my own dimensions", symbol: "pencil.and.outline") {
                    app.store.openDialog("editTruck", "new")
                }
                if !app.state.customTrucks.isEmpty() {
                    saved
                }
                presets
            }
            .navigationTitle("Add a truck")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { app.store.openDialog(nil) }
                }
            }
        }
    }

    private func heading(_ words: String, _ symbol: String) -> some View {
        Label(words, systemImage: symbol)
            .font(.headline)
            .accessibilityAddTraits(.isHeader)
    }

    @ViewBuilder private var saved: some View {
        heading("Your saved trucks", "bookmark")
        TileGrid(210) {
            ForEach(Array(app.state.customTrucks.a.enumerated()), id: \.offset) { item in
                savedCard(item.element)
            }
        }
    }

    private func savedCard(_ c: PyDict) -> some View {
        let truck: PyDict? = calmly { try Docs.map(c, "truck") }
        let label: String = Docs.str(c, "label", "")
        let key: String? = Docs.str(c, "key")
        return TruckTemplateCard(label: label, note: calmly { try TruckModel.savedNote(c) }, truck: truck,
                                 lengthUnit: app.lengthUnit, weightUnit: app.weightUnit,
                                 pick: { pick(truck, label, Docs.str(truck, "preset")) },
                                 delete: { app.store.deleteCustomTruck(key) })
    }

    @ViewBuilder private var presets: some View {
        heading("Standard equipment", "box.truck")
        Callout(.WARNING, "", [TruckModel.UNVERIFIED_TEXT + ". Real trailers differ by make, year and options."])
        TileGrid(210) {
            ForEach(Array(truckMaps(app.state.boot, "presets").a.enumerated()), id: \.offset) { item in
                presetCard(item.element)
            }
        }
    }

    private func presetCard(_ p: PyDict) -> some View {
        let label: String = Docs.str(p, "label", "")
        return TruckTemplateCard(label: label, note: Docs.str(p, "note"), truck: calmly { try Docs.map(p, "truck") },
                                 lengthUnit: app.lengthUnit, weightUnit: app.weightUnit,
                                 pick: { pick(calmly { try TruckModel.presetTemplate(p) }, label, Docs.str(p, "key")) },
                                 delete: nil)
    }

    private func pick(_ template: PyDict?, _ label: String, _ presetKey: String?) {
        do {
            try app.store.addTruck(template, label, presetKey)
            app.store.openDialog(nil)
        } catch {
            _ = app.store.toasts().error("The truck could not be added", UiApi.errorText(error))
        }
    }
}

/// A truck to start from: press to add it.
struct TruckTemplateCard: View {
    let label: String
    let note: String?
    let truck: PyDict?
    let lengthUnit: String
    let weightUnit: String
    let pick: () -> Void
    let delete: (() -> Void)?

    var body: some View {
        ZStack(alignment: .topTrailing) {
            Button(action: pick) { words }
                .buttonStyle(.plain)
            if let remove = delete {
                Button(role: .destructive, action: remove) {
                    Image(systemName: "trash")
                        .frame(minWidth: TruckSize.touch, minHeight: TruckSize.touch)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
                .accessibilityLabel("Delete saved truck " + label)
            }
        }
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(label)
                .font(.subheadline.weight(.medium))
                .padding(.trailing, delete == nil ? 0 : 32)
            Group {
                Text(calm("") { try TruckModel.dimsText(truck ?? PyDict(), lengthUnit) })
                Text(calm("") { try TruckModel.cardPayloadText(truck, weightUnit) })
                if let n = note, !n.isEmpty {
                    Text(n)
                }
            }
            .font(.caption)
            .monospacedDigit()
            .foregroundStyle(.secondary)
        }
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, minHeight: 72, alignment: .topLeading)
        .padding(12)
        .background(Color.card, in: RoundedRectangle(cornerRadius: 10))
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}
