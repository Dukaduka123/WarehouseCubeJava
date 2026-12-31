import SwiftUI
import WarehouseCubeKit

/// Holds the tools of the manual adjustment, and which coordinate is being typed.
final class ViewerAdjusting: ObservableObject {
    private(set) var model: AdjustModel?
    private weak var store: Store?
    /// The coordinate that is being edited ("x", "y", "z"). It stays until what was typed has been taken.
    private(set) var editing: String?
    private var unit: String?

    func of(_ store: Store) -> AdjustModel {
        if let made = model {
            return made
        }
        let made = AdjustModel(store)
        made.onChange = { [weak self] in
            self?.objectWillChange.send()
        }
        model = made
        self.store = store
        return made
    }

    func again() {
        objectWillChange.send()
    }

    func begin(_ axis: String) {
        if editing != axis {
            finishTyping()
        }
        editing = axis
        unit = store?.get().selected
    }

    /// Take what was typed. For another unit than the one it was typed for it does not count.
    func finishTyping() {
        guard let axis = editing, let m = model else {
            return
        }
        editing = nil
        if store?.get().selected == unit {
            calm(()) { try m.commit(axis) }
        }
        objectWillChange.send()
    }

    /// Do something with the unit, after what was typed was taken. While the plan is being checked nothing is changed.
    func act(_ work: (AdjustModel) throws -> Void) {
        finishTyping()
        guard let m = model, let s = store?.get(), !s.adjustBusy else {
            return
        }
        calm(()) { try work(m) }
        objectWillChange.send()
    }
}

/// The tools of the manual adjustment. (Java: CenterPanel.AdjustBar)
struct ViewerAdjust: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var holder: ViewerAdjusting
    @FocusState private var focus: String?

    init(holder: ViewerAdjusting) {
        self.holder = holder
    }

    var body: some View {
        let model: AdjustModel = holder.of(app.store)
        let shown: AdjustModel.View? = calmly { try model.render(app.state, holder.editing) }
        return Group {
            if let v = shown {
                VStack(alignment: .leading, spacing: 10) {
                    head(v)
                    if let u = v.unit {
                        unit(u, model)
                    } else {
                        Text(v.hint)
                            .font(.sm)
                            .foregroundStyle(Color.faded)
                    }
                    locks(v)
                    problems(v)
                }
            }
        }
        .onChange(of: focus) { (now: String?) in
            if let axis = now {
                holder.begin(axis)
            } else {
                holder.finishTyping()
            }
        }
        .onDisappear { holder.finishTyping() }
    }

    // ---- the state of the plan

    private func head(_ v: AdjustModel.View) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) {
                state(v)
                Spacer(minLength: 8)
                history(v)
            }
            VStack(alignment: .leading, spacing: 8) {
                state(v)
                history(v)
            }
        }
    }

    private func state(_ v: AdjustModel.View) -> some View {
        HStack(spacing: 8) {
            Text("Manual adjustment")
                .font(.smMedium)
            Pill(v.status, v.valid ? .SUCCESS : .DANGER)
            if v.checking {
                ProgressView()
                    .controlSize(.small)
                    .accessibilityLabel("Checking…")
            }
        }
    }

    private func history(_ v: AdjustModel.View) -> some View {
        HStack(spacing: 6) {
            ViewerIconButton(symbol: "arrow.uturn.backward", label: "Undo", tip: "Undo (⌘Z)") {
                holder.act { _ in app.store.adjustUndo() }
            }
            .disabled(!v.canUndo)
            ViewerIconButton(symbol: "arrow.uturn.forward", label: "Redo", tip: "Redo (⇧⌘Z)") {
                holder.act { _ in app.store.adjustRedo() }
            }
            .disabled(!v.canRedo)
            Button {
                holder.act { _ in app.store.reoptimizeRest() }
            } label: {
                Label("Re-optimize the rest", systemImage: "arrow.triangle.2.circlepath")
                    .frame(minHeight: ViewerSize.press - 14)
            }
            .buttonStyle(.main)
            .disabled(!v.canReoptimize)
            .help(v.reoptimizeTip)
            .accessibilityHint(v.reoptimizeTip)
        }
    }

    // ---- the selected unit

    private func unit(_ u: AdjustModel.Unit, _ model: AdjustModel) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Text(u.name)
                    .font(.smMedium)
                    .lineLimit(1)
                Text(u.step)
                    .font(.xs)
                    .monospacedDigit()
                    .foregroundStyle(Color.faded)
                if u.locked {
                    Label("Locked", systemImage: "lock.fill")
                        .font(.xs)
                }
            }
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .top, spacing: 16) {
                    place(u, model).frame(minWidth: 340, idealWidth: 340, maxWidth: .infinity, alignment: .leading)
                    pad(u, model)
                }
                VStack(alignment: .leading, spacing: 10) {
                    pad(u, model)
                    place(u, model)
                }
            }
        }
    }

    private func place(_ u: AdjustModel.Unit, _ model: AdjustModel) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .bottom, spacing: 8) {
                coordinate("From front wall", "x", model.x)
                coordinate("From left wall", "y", model.y)
                coordinate("Above floor", "z", model.z)
            }
            .disabled(u.frozen)
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 6) {
                    turn(u)
                    lock(u)
                    remove(u)
                }
                VStack(alignment: .leading, spacing: 6) {
                    turn(u)
                    HStack(spacing: 6) {
                        lock(u)
                        remove(u)
                    }
                }
            }
        }
    }

    private func coordinate(_ name: String, _ axis: String, _ field: CoordField) -> some View {
        let text = Binding<String>(
            get: { field.text },
            set: { (typed: String) in
                // a field that is no longer typed in only repeats what it shows
                if field.text != typed && focus == axis {
                    holder.begin(axis)
                    field.text = typed
                    holder.again()
                }
            })
        return Labeled(name) {
            HStack(spacing: 4) {
                TextField(name, text: text)
                    .textFieldStyle(ThemeField())
                    #if os(iOS)
                    .keyboardType(.numbersAndPunctuation)
                    #endif
                    .focused($focus, equals: axis)
                    .onSubmit { focus = nil }
                    .accessibilityLabel(name)
                    .accessibilityHint(field.lengthUnit)
                Text(field.lengthUnit)
                    .font(.xs)
                    .foregroundStyle(Color.faded)
                    .accessibilityHidden(true)
            }
        }
    }

    private func turn(_ u: AdjustModel.Unit) -> some View {
        let choice = Binding<Int>(
            get: { u.orientation },
            set: { (index: Int) in
                if index >= 0 && index != u.orientation {
                    holder.act { m in try m.turn(index) }
                }
            })
        return Picker("Orientation", selection: choice) {
            if u.orientation < 0 {
                Text(u.orientationPrompt).tag(-1)
            }
            ForEach(Array(u.orientations.a.enumerated()), id: \.offset) { item in
                Text(item.element).tag(item.offset)
            }
        }
        .selectBox("Orientation", u.orientation >= 0 && u.orientation < u.orientations.a.count ? u.orientations.a[u.orientation] : u.orientationPrompt)
        .frame(minHeight: ViewerSize.press)
        .disabled(!u.canTurn)
    }

    private func lock(_ u: AdjustModel.Unit) -> some View {
        Button {
            holder.act { m in try m.toggleLock() }
        } label: {
            Label(u.lockLabel, systemImage: u.locked ? "lock.open" : "lock")
                .frame(minHeight: ViewerSize.press - 14)
        }
        .buttonStyle(.outline)
        .disabled(!u.canLock)
    }

    private func remove(_ u: AdjustModel.Unit) -> some View {
        Button(role: .destructive) {
            holder.act { m in try m.remove() }
        } label: {
            Label("Remove from plan", systemImage: "trash")
                .frame(minHeight: ViewerSize.press - 14)
        }
        .buttonStyle(.outline)
        .disabled(u.frozen)
    }

    // ---- the buttons that move it

    private func pad(_ u: AdjustModel.Unit, _ model: AdjustModel) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Grid(horizontalSpacing: 4, verticalSpacing: 4) {
                ForEach(0..<3, id: \.self) { row in
                    GridRow {
                        ForEach(0..<3, id: \.self) { column in
                            cell(column, row)
                        }
                    }
                }
            }
            .disabled(u.frozen)
            .accessibilityElement(children: .contain)
            .accessibilityLabel("Move the unit")
            Labeled("Step") { steps(model) }
                .frame(width: 110)
        }
    }

    @ViewBuilder private func cell(_ column: Int, _ row: Int) -> some View {
        if let m: AdjustModel.Move = AdjustModel.MOVES.a.first(where: { $0.column == column && $0.row == row }) {
            ViewerIconButton(symbol: ViewerAdjust.symbol(m), label: m.label, tip: m.tip) {
                holder.act { model in try model.move(m) }
            }
            .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Color.ink.opacity(0.2)).allowsHitTesting(false))
        } else {
            Color.clear
                .frame(width: ViewerSize.press, height: ViewerSize.press)
                .accessibilityHidden(true)
        }
    }

    private static func symbol(_ m: AdjustModel.Move) -> String {
        switch m.axis {
        case "x": return m.direction < 0 ? "arrow.up" : "arrow.down"
        case "y": return m.direction < 0 ? "arrow.left" : "arrow.right"
        default: return m.direction > 0 ? "arrow.up.to.line" : "arrow.down.to.line"
        }
    }

    private func steps(_ model: AdjustModel) -> some View {
        let choice = Binding<Double>(
            get: { model.step() },
            set: { (cm: Double) in
                model.pickStep(cm)
                holder.again()
            })
        return Picker("Step", selection: choice) {
            ForEach(Array(model.steps.a.enumerated()), id: \.offset) { item in
                Text(item.element.label).tag(item.element.cm)
            }
        }
        .selectBox("Step", model.steps.a.first { $0.cm == choice.wrappedValue }?.label ?? "")
        .fixedSize()
        .frame(minHeight: ViewerSize.press)
    }

    // ---- all units

    private func locks(_ v: AdjustModel.View) -> some View {
        HStack(spacing: 10) {
            Button {
                holder.act { m in try m.lockAll(true) }
            } label: {
                Text("Lock all").frame(minHeight: ViewerSize.press)
            }
            .disabled(!v.canLockAll)
            Button {
                holder.act { m in try m.lockAll(false) }
            } label: {
                Text("Unlock all").frame(minHeight: ViewerSize.press)
            }
            .disabled(!v.canUnlockAll)
            Text(v.lockedText)
                .font(.xs)
                .monospacedDigit()
                .foregroundStyle(Color.faded)
        }
        .buttonStyle(.words)
        .font(.sm)
    }

    @ViewBuilder private func problems(_ v: AdjustModel.View) -> some View {
        if let e = v.error {
            Callout(.DANGER, "", [e])
        }
        if !v.violations.isEmpty() {
            Callout(.DANGER, AdjustModel.VIOLATIONS_TITLE, v.violations.a)
        }
    }
}
