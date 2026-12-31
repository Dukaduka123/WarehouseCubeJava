import SwiftUI
import WarehouseCubeKit

/// The middle of the Truck section: the trucks of the plan, the 3D view, and under it the loading
/// sequence, the loading instructions or the manual adjustment. (Java: CenterPanel)
struct TruckCenter: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var stage = ViewerStage()
    @StateObject private var player = ViewerPlayer()
    @StateObject private var adjust = ViewerAdjusting()

    init() {
    }

    var body: some View {
        let s: AppState = app.state
        return GeometryReader { (g: GeometryProxy) in
            if let panel: CenterLogic.Panel = calmly({ try CenterLogic.panel(s) }) {
                content(s, panel, g.size)
            }
        }
        .background(Color.page)
        .onAppear {
            ViewerCapture.attach(stage, app.store)
            player.start(app.store)
        }
        .onDisappear {
            ViewerCapture.detach(stage)
            player.stop()
        }
        .onReceive(app.$state) { _ in player.sync() }
    }

    private func content(_ s: AppState, _ panel: CenterLogic.Panel, _ size: CGSize) -> some View {
        // a phone on its side has no height to give away: the tools go beside the view
        let beside: Bool = size.height < 460 && size.width > 600 && panel.plan != nil
        let layout: AnyLayout = beside ? AnyLayout(HStackLayout(spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
        return VStack(spacing: 0) {
            ViewerTruckTabs()
            banners(panel)
            layout {
                picture(s, panel, size)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                if let plan = panel.plan {
                    if beside {
                        ScrollView { bottom(s, panel, plan) }
                            .frame(width: Swift.min(360, size.width * 0.46))
                            .background(Color.card)
                    } else {
                        Divider()
                        ViewerFitScroll((size.height * 0.46).rounded(.down)) { bottom(s, panel, plan) }
                            .background(Color.card)
                    }
                }
            }
        }
    }

    @ViewBuilder private func banners(_ panel: CenterLogic.Panel) -> some View {
        if panel.outdated {
            Callout(.WARNING, CenterLogic.OUTDATED_TITLE, [CenterLogic.OUTDATED_TEXT]) {
                Button(CenterLogic.OUTDATED_BUTTON) { app.store.optimize() }
                    .buttonStyle(.main)
                    .disabled(!panel.canOptimize)
            }
            .padding(8)
        }
        if panel.invalid {
            Callout(.DANGER, CenterLogic.INVALID_TITLE, [CenterLogic.INVALID_BANNER])
                .padding(8)
        }
    }

    // ---- the view and what stands over it

    private func picture(_ s: AppState, _ panel: CenterLogic.Panel, _ size: CGSize) -> some View {
        ZStack {
            if panel.drawn, let feed: ViewerFeed = calmly({ try ViewerFeed.truck(s, panel) }) {
                ViewerPanel(stage: stage, feed: feed, label: "3D view of the truck", keys: keys(s, panel), onSelect: select, onKey: key)
                    .opacity(panel.outdated ? 0.6 : 1)
            } else {
                Color.page
                    .accessibilityElement()
                    .accessibilityLabel("3D view, empty until a truck is added")
            }
            if panel.outdated {
                stamp
            }
            if panel.hinted, let hint: CenterLogic.Hint = calmly({ try CenterLogic.hint(s, panel) }) {
                VStack {
                    Spacer(minLength: 0)
                    ViewerHint(hint: hint, narrow: size.width < 560) { app.store.optimize() }
                }
                .padding(.horizontal, 12)
                .padding(.bottom, panel.drawn ? 40 : 24)
            }
        }
    }

    private var stamp: some View {
        VStack {
            Text(CenterLogic.OUTDATED_STAMP)
                .font(.lgMedium)
                .foregroundStyle(Tone.WARNING.color)
                .padding(.horizontal, 14)
                .padding(.vertical, 6)
                .background(Color.card.opacity(0.92), in: RoundedRectangle(cornerRadius: 6))
                .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Tone.WARNING.color, lineWidth: 2))
            Spacer(minLength: 0)
        }
        .padding(.top, 64)
        .allowsHitTesting(false)
    }

    private func select(_ step: Int?) {
        // what was typed belongs to the unit that is still selected
        adjust.finishTyping()
        calm(()) { try CenterLogic.select(app.store, step) }
    }

    // ---- the keyboard (Java: AppShell.onKey)

    private func keys(_ s: AppState, _ panel: CenterLogic.Panel) -> Bool {
        return panel.plan != nil && s.section == "truck" && s.dialog == nil && s.confirm == nil
            && (panel.mode == "adjust" || panel.mode == "instructions")
    }

    private func key(_ key: ViewerKey) -> Bool {
        let store: Store = app.store
        let s: AppState = store.get()
        if s.boot == nil || s.dialog != nil || s.confirm != nil || s.section != "truck" {
            return false
        }
        if s.mode == "adjust" {
            switch key {
            case .undo: store.adjustUndo()
            case .redo: store.adjustRedo()
            default: return false
            }
            return true
        }
        let n: Int = calm(0) { try Playback.units(s) }
        if s.mode != "instructions" || n == 0 {
            return false
        }
        let at: Int = s.upTo ?? 1
        switch key {
        case .next: calm(()) { try CenterLogic.go(store, at + 1) }
        case .previous: calm(()) { try CenterLogic.go(store, at - 1) }
        case .first: calm(()) { try CenterLogic.go(store, 1) }
        case .last: calm(()) { try CenterLogic.go(store, n) }
        case .play: store.setPlaying(!s.playing)
        default: return false
        }
        return true
    }

    // ---- the panel below

    private func bottom(_ s: AppState, _ panel: CenterLogic.Panel, _ plan: PyDict) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            modes(panel)
            Text(panel.mode == "instructions" ? CenterLogic.VIEWING_ONLY : panel.loadedText)
                .font(.xs)
                .foregroundStyle(Color.faded)
                .monospacedDigit()
            if panel.mode == "instructions" {
                ViewerInstructions(plan: plan, placements: panel.placements)
            } else if panel.mode == "adjust" {
                ViewerAdjust(holder: adjust)
            } else {
                ViewerSequence(n: panel.placements.size())
            }
            #if os(iOS)
            if panel.mode != "adjust" {
                TruckPhotoButton(panel: panel)
            }
            #endif
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func modes(_ panel: CenterLogic.Panel) -> some View {
        let mode = Binding<String>(
            get: { panel.mode },
            set: { (next: String) in
                adjust.finishTyping()
                app.store.setMode(next)
            })
        return ViewThatFits(in: .horizontal) {
            modePicker(mode, false).fixedSize()
            modePicker(mode, true)
        }
        .disabled(panel.running)
    }

    private func modePicker(_ mode: Binding<String>, _ short: Bool) -> some View {
        Picker("What the lower panel shows", selection: mode) {
            ForEach(Array(CenterLogic.MODES.a.enumerated()), id: \.offset) { item in
                Text(short ? TruckCenter.short(item.element) : item.element.label)
                    .accessibilityLabel(item.element.label)
                    .tag(item.element.key)
            }
        }
        .pickerStyle(.segmented)
        .labelsHidden()
    }

    private static func short(_ mode: CenterLogic.Mode) -> String {
        switch mode.key {
        case "instructions": return "Instructions"
        case "adjust": return "Adjust"
        default: return mode.label
        }
    }
}

/// Plays the loading sequence while the view is there.
private final class ViewerPlayer: ObservableObject {
    private var playback: Playback?

    func start(_ store: Store) {
        let p: Playback = playback ?? Playback(store)
        playback = p
        calm(()) { try p.start() }
    }

    func stop() {
        playback?.stop()
    }

    func sync() {
        if let p = playback {
            calm(()) { try p.sync() }
        }
    }
}

/// One tab for every truck of the plan, when there are two or more.
private struct ViewerTruckTabs: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        let tabs: [CenterLogic.Tab] = calm([]) { try CenterLogic.tabs(app.state).a }
        if !tabs.isEmpty {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 4) {
                    ForEach(Array(tabs.enumerated()), id: \.offset) { item in
                        tab(item.element)
                    }
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
            }
            .fixedSize(horizontal: false, vertical: true)
        }
    }

    private func tab(_ t: CenterLogic.Tab) -> some View {
        Button {
            app.store.selectPlan(t.id)
        } label: {
            HStack(spacing: 6) {
                Text(t.label)
                    .fontWeight(t.selected ? .semibold : .regular)
                Text(t.share)
                    .foregroundStyle(Color.faded)
                if t.invalid {
                    Image(systemName: Tone.DANGER.symbol)
                        .foregroundStyle(Tone.DANGER.color)
                        .accessibilityLabel("Invalid plan")
                }
            }
            .font(.sm)
            .monospacedDigit()
            .padding(.horizontal, 12)
            .frame(minHeight: ViewerSize.press)
            .background(Color.brand.opacity(t.selected ? 0.16 : 0.001), in: RoundedRectangle(cornerRadius: 6))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .help(t.tip)
        .accessibilityHint(t.tip)
        .accessibilityAddTraits(t.selected ? [.isSelected] : [])
    }
}

/// The three steps to a first plan, over the view while there is no plan.
private struct ViewerHint: View {
    let hint: CenterLogic.Hint
    let narrow: Bool
    let go: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(hint.title)
                .font(.smMedium)
            if narrow {
                VStack(alignment: .leading, spacing: 6) { steps }
            } else {
                HStack(spacing: 16) { steps }
            }
            if hint.go {
                Button(action: go) {
                    Label("Optimize Load", systemImage: "sparkles")
                        .frame(minHeight: ViewerSize.press - 14)
                }
                .buttonStyle(.main)
            }
        }
        .viewerCard(14)
    }

    private var steps: some View {
        ForEach(Array(hint.steps.a.enumerated()), id: \.offset) { item in
            step(item.element)
        }
    }

    private func step(_ one: CenterLogic.HintStep) -> some View {
        HStack(spacing: 6) {
            Image(systemName: one.done ? "checkmark.circle.fill" : "\(one.number).circle")
                .foregroundStyle(one.done ? Tone.SUCCESS.color : Color.ink)
            Text(one.text)
                .strikethrough(one.done)
                .foregroundStyle(one.done ? Color.faded : Color.ink)
        }
        .font(.sm)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(one.number). \(one.text)")
        .accessibilityValue(one.done ? "Done" : "To do")
    }
}
