import SwiftUI
import WarehouseCubeKit

/// The pallet the loader is about, big enough to read at arm's length: which one, and where it goes.
struct LoadingPalletCard: View {
    @EnvironmentObject private var app: AppModel
    let seq: LoadingModel.Sequence
    @Binding var at: Int?

    var body: some View {
        if let current: PyDict = seq.current(at) {
            Card {
                VStack(alignment: .leading, spacing: 8) {
                    heading(current)
                    lines(current)
                }
                ForEach(Array(warnings(current).enumerated()), id: \.offset) { item in
                    Callout(LoadingModel.warningTone(item.element), "", [item.element])
                }
                if at == nil {
                    Button {
                        at = calmly { try seq.pick(Docs.str(current, "label")) }
                    } label: {
                        Label("Show it in the trailer", systemImage: "cube.transparent")
                    }
                    .buttonStyle(.bordered)
                }
            }
        } else {
            Callout(.SUCCESS, LoadingLogic.COMPLETE_TITLE, [LoadingLogic.COMPLETE_TEXT])
        }
    }

    @ViewBuilder private func heading(_ current: PyDict) -> some View {
        Text(calm("") { try seq.panelHead(current) })
            .font(.subheadline.weight(.medium))
            .foregroundStyle(.secondary)
        Text(Docs.str(current, "label", ""))
            .font(.system(.largeTitle, design: .rounded).weight(.heavy))
            .lineLimit(2)
            .minimumScaleFactor(0.5)
            .textSelection(.enabled)
        if let riding: String = calmly({ try LoadingLogic.ridingText(seq, current) }) {
            Text(riding)
                .font(.headline)
        }
        Text(calm("") { try WhLabels.positionText(current, app.lengthUnit) })
            .font(.title3.weight(.semibold))
            .fixedSize(horizontal: false, vertical: true)
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color.accentColor.opacity(0.12), in: RoundedRectangle(cornerRadius: 10))
    }

    private func lines(_ current: PyDict) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(calm("") { try seq.dimsLine(current, app.lengthUnit) })
            Text(calm("") { try seq.grossLine(current, app.weightUnit) })
            if let kind: String = calmly({ try seq.kindLine(current) }) {
                Text(kind)
            }
            if let later: String = calmly({ try LoadingLogic.laterText(seq, current) }) {
                Text(later)
            }
        }
        .font(.subheadline)
        .fixedSize(horizontal: false, vertical: true)
    }

    private func warnings(_ current: PyDict) -> [String] {
        calm([]) { try Vals.texts(current, "warnings").a }
    }
}

/// The button that says the next pallet stands where it should.
struct LoadingConfirmButton: View {
    @EnvironmentObject private var app: AppModel
    let seq: LoadingModel.Sequence
    @Binding var at: Int?
    @Binding var said: LoadingSaid?

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let s = said {
                LoadingSaidLine(said: s)
            }
            Button(action: confirm) {
                Label(calm("") { try seq.confirmText() }, systemImage: "checkmark")
                    .font(.headline)
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(.borderedProminent)
            .disabled(calm(true) { try LoadingLogic.confirmDisabled(seq, app.state.whBusy) })
        }
    }

    private func confirm() {
        guard let label: String = Docs.str(seq.next(), "label"),
              let action: PyDict = calmly({ try LoadingLogic.confirmAction(label) }) else {
            return
        }
        // said here and not in a message over the window, which would lie on this button
        app.store.whAct(action, true).thenRun { ok in
            if ok {
                said = LoadingSaid(words: label + " is confirmed as loaded.", done: true)
                at = nil
            } else {
                said = nil
            }
        }
    }
}

struct LoadingSaidLine: View {
    let said: LoadingSaid

    var body: some View {
        let tone: Tone = said.done ? .SUCCESS : .DANGER
        return Label(said.words, systemImage: tone.symbol)
            .font(.subheadline)
            .foregroundStyle(tone.color)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// Confirming by the label: typed, or read by a barcode scanner, which types it and presses return.
struct LoadingConfirmCard: View {
    @EnvironmentObject private var app: AppModel
    let seq: LoadingModel.Sequence
    @Binding var at: Int?
    @Binding var said: LoadingSaid?
    /// The big button is in the card; on a phone it stands at the bottom of the screen instead.
    let withButton: Bool

    @State private var text = ""
    @FocusState private var focused: Bool

    var body: some View {
        Card("Confirm") {
            if let title: String = calmly({ try LoadingLogic.notReadyTitle(seq) }) {
                Callout(.WARNING, title, [LoadingLogic.NOT_READY_TEXT])
            }
            HStack(spacing: 8) {
                Image(systemName: "barcode.viewfinder")
                    .font(.title2)
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)
                field
                Button("Confirm", action: scanned)
                    .buttonStyle(.bordered)
                    .controlSize(.large)
                    .disabled(calm(true) { try LoadingLogic.scanDisabled(text, app.state.whBusy) })
            }
            if withButton {
                LoadingConfirmButton(seq: seq, at: $at, said: $said)
            }
            Text(LoadingLogic.CONFIRM_NOTE)
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .onAppear {
            #if os(macOS)
            focused = true
            #endif
        }
    }

    private var field: some View {
        TextField("Scan or type the pallet label", text: $text)
            .focused($focused)
            .textFieldStyle(.roundedBorder)
            .font(.title3)
            .autocorrectionDisabled()
            #if os(iOS)
            .textInputAutocapitalization(.characters)
            #endif
            .submitLabel(.done)
            .onSubmit { scanned() }
            .accessibilityLabel("Pallet label or barcode")
    }

    /// The field is emptied and keeps the keyboard at once, so that the next scan starts a new label.
    private func scanned() {
        let typed: String = text
        if Js.trim(typed).isEmpty {
            return
        }
        guard let step: LoadingLogic.ScanStep = calmly({ try LoadingLogic.onScan(seq, typed) }) else {
            return
        }
        text = ""
        if let label = step.show {
            at = calmly { try seq.pick(label) }
        }
        app.store.whAct(step.action, step.confirms).thenRun { ok in
            let label: String = Docs.str(step.action, "label", typed)
            said = ok ? LoadingSaid(words: label + " is confirmed as loaded.", done: true)
                : LoadingSaid(words: "Not confirmed: " + typed, done: false)
            if ok && step.confirms {
                at = nil
            }
        }
        DispatchQueue.main.async {
            focused = true
        }
    }
}

/// What is entered about a pallet that was put somewhere else.
struct LoadingEntry {
    let label: String
    var x: Double?
    var y: Double?
    var rotated: Bool
    var on: String
}

/// Another position than planned, and what cannot be loaded.
struct LoadingElsewhereCard: View {
    @EnvironmentObject private var app: AppModel
    let seq: LoadingModel.Sequence
    @Binding var at: Int?

    @State private var entry: LoadingEntry? = nil

    var body: some View {
        if let current: PyDict = seq.current(at), calm(false, { try seq.mayGoElsewhere(current) }) {
            let label: String = Docs.str(current, "label", "")
            Card("Put somewhere else?") {
                if let e = entry, e.label == label {
                    editor(e, current)
                } else {
                    Button("Record the actual position…") { open(current, label) }
                        .buttonStyle(.bordered)
                }
                Button("Cannot load it: report an exception", role: .destructive) { report(label) }
                    .buttonStyle(.borderless)
                    .frame(minHeight: 32)
            }
        }
    }

    @ViewBuilder private func editor(_ e: LoadingEntry, _ current: PyDict) -> some View {
        PlannerFieldGrid {
            PlannerUnitField(name: "From the front wall", quantity: .length, value: e.x, unit: app.lengthUnit, live: true) { v in
                entry?.x = v
            }
            PlannerUnitField(name: "From the left wall", quantity: .length, value: e.y, unit: app.lengthUnit, live: true) { v in
                entry?.y = v
            }
        }
        Toggle("Turned a quarter (its width along the trailer)", isOn: rotated)
            .font(.subheadline)
        Labeled("Stands on") {
            Picker("Stands on", selection: on) {
                ForEach(Array(floor.enumerated()), id: \.element.value) { item in
                    Text(item.element.label).tag(item.element.value)
                }
            }
            .labelsHidden()
            .pickerStyle(.menu)
        }
        PlannerFlow(spacing: 8) {
            Button(calm("") { try LoadingLogic.elsewhereText(current) }) { record(e.label) }
                .buttonStyle(.borderedProminent)
                .disabled(LoadingLogic.elsewhereDisabled(typed(e), app.state.whBusy))
            Button("Cancel") { entry = nil }
                .buttonStyle(.bordered)
        }
    }

    private var floor: [PalletsLogic.Option] {
        calm([]) { try LoadingLogic.standsOnOptions(seq).a }
    }

    private var rotated: Binding<Bool> {
        Binding(get: { entry?.rotated ?? false }, set: { entry?.rotated = $0 })
    }

    private var on: Binding<String> {
        Binding(get: { entry?.on ?? "" }, set: { entry?.on = $0 })
    }

    private func typed(_ e: LoadingEntry) -> LoadingLogic.Elsewhere {
        LoadingLogic.Elsewhere(e.x, e.y, e.rotated, e.on)
    }

    private func open(_ current: PyDict, _ label: String) {
        if let s: LoadingLogic.Elsewhere = calmly({ try LoadingLogic.elsewhereStart(current) }) {
            entry = LoadingEntry(label: label, x: s.x, y: s.y, rotated: s.rotated, on: s.on)
        }
    }

    private func record(_ label: String) {
        PlannerDoing.leaveFields()
        guard let e = entry, e.label == label, let action: PyDict = calmly({ try LoadingLogic.elsewhereAction(label, typed(e)) }) else {
            return
        }
        let q: PalletsLogic.Question = LoadingLogic.elsewhereQuestion(label)
        app.ask(q.title, q.description, q.confirm, q.destructive) {
            app.store.whAct(action).thenRun { done in
                if done {
                    entry = nil
                    at = nil
                }
            }
        }
    }

    private func report(_ label: String) {
        let q: PalletsLogic.Question = LoadingLogic.exceptionQuestion(label)
        app.ask(q.title, q.description, q.confirm, q.destructive) {
            if let action: PyDict = calmly({ try LoadingLogic.exceptionAction(label) }) {
                app.store.whAct(action)
            }
        }
    }
}

/// Taking back the pallet that was loaded last.
struct LoadingMistakeCard: View {
    @EnvironmentObject private var app: AppModel
    let pallets: PyList

    var body: some View {
        if let words: String = calmly({ try LoadingLogic.undoText(pallets) }) {
            Card("Mistake?") {
                Button {
                    undo()
                } label: {
                    Label(words, systemImage: "arrow.uturn.backward")
                        .multilineTextAlignment(.leading)
                }
                .buttonStyle(.bordered)
            }
        }
    }

    private func undo() {
        guard let last: PyDict = calmly({ try LoadingModel.lastLoaded(pallets) }), let label: String = Docs.str(last, "label") else {
            return
        }
        let q: PalletsLogic.Question = LoadingLogic.unloadQuestion(label)
        app.ask(q.title, q.description, q.confirm, q.destructive) {
            if let action: PyDict = calmly({ try PalletsLogic.unloadAction(label) }) {
                app.store.whAct(action)
            }
        }
    }
}
