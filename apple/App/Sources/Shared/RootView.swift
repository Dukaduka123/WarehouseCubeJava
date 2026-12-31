import SwiftUI
import UniformTypeIdentifiers
import WarehouseCubeKit

/// The frame of the app, as in the desktop program: the top bar, the row of sections, the chosen one,
/// and what belongs to the whole window: dialogs, questions, short messages, files dropped on it.
struct RootView: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.colorScheme) private var scheme
    @State private var dropping = false

    var body: some View {
        Group {
            if app.state.boot != nil {
                frame
            } else {
                BootView()
            }
        }
        .overlay(alignment: .bottom) { ToastStack() }
        .overlay {
            if dropping {
                RoundedRectangle(cornerRadius: 8)
                    .strokeBorder(Color.brand, style: StrokeStyle(lineWidth: 3, dash: [10]))
                    .overlay(Label("Drop the file to import it", systemImage: "square.and.arrow.down").font(.lgMedium))
                    .background(Color.brand.opacity(0.15), in: RoundedRectangle(cornerRadius: 8))
                    .padding(24)
                    .allowsHitTesting(false)
            }
        }
        .onDrop(of: [UTType.fileURL], isTargeted: $dropping, perform: drop)
        .onOpenURL { app.take($0) }
        .sheet(isPresented: dialogShown) {
            DialogView(name: app.state.dialog ?? "")
                .environmentObject(app)
        }
        .alert(app.state.confirm?.title ?? "", isPresented: asking, presenting: app.state.confirm) { question in
            Button("Cancel", role: .cancel) { app.store.answer(false) }
            Button(question.confirm ?? "Confirm", role: question.destructive ? .destructive : nil) { app.store.answer(true) }
        } message: { question in
            Text(question.description ?? "")
        }
        .themed()
        .preferredColorScheme(app.state.theme == "system" ? nil : app.state.theme == "dark" ? .dark : .light)
        .onChange(of: scheme) { _ in app.store.systemThemeChanged() }
    }

    private var frame: some View {
        GeometryReader { geo in
            VStack(spacing: 0) {
                TopBar(wide: geo.size.width >= 760)
                SectionTabs()
                NavigationStack {
                    SectionView(section: app.state.section)
                        #if os(iOS)
                        .toolbar(.hidden, for: .navigationBar)
                        #endif
                }
            }
        }
        .background(Color.page.ignoresSafeArea())
    }

    private var dialogShown: Binding<Bool> {
        Binding(get: { app.state.boot != nil && app.state.dialog != nil }, set: { shown in
            if !shown && app.state.dialog != nil {
                app.store.openDialog(nil)
            }
        })
    }

    private var asking: Binding<Bool> {
        Binding(get: { app.state.confirm != nil && app.state.dialog == nil }, set: { shown in
            if !shown && app.state.confirm != nil {
                app.store.answer(false)
            }
        })
    }

    private func drop(_ providers: [NSItemProvider]) -> Bool {
        guard let one = providers.first(where: { $0.hasItemConformingToTypeIdentifier(UTType.fileURL.identifier) }) else {
            return false
        }
        _ = one.loadObject(ofClass: URL.self) { url, _ in
            if let u = url {
                DispatchQueue.main.async { app.take(u) }
            }
        }
        return true
    }
}

/// The start-up screen, until the backend has answered.
struct BootView: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        VStack(spacing: 12) {
            if let error = app.state.bootError {
                Callout(.DANGER, "WarehouseCube could not start", [error])
                Button("Try again") {
                    app.store.clearBootError()
                    app.store.start()
                }
                .buttonStyle(.main)
            } else {
                ProgressView()
                Text("Starting WarehouseCube…")
                    .foregroundStyle(Color.faded)
            }
        }
        .frame(maxWidth: 448)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding()
        .background(Color.page)
    }
}

/// The screen of one section.
struct SectionView: View {
    let section: String

    var body: some View {
        Group {
            switch section {
            case "truck": TruckScreen()
            case "freight": FreightScreen()
            case "pallets": PalletsScreen()
            case "consolidation": ConsolidationScreen()
            case "planner": PlannerScreen()
            case "loading": LoadingScreen()
            case "results": ResultsScreen()
            default: EmptyView()
            }
        }
        .navigationTitle(Store.SECTIONS.a.first { $0.key == section }?.label ?? "")
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
    }
}

/// A dialog the state opens by its name. Questions asked while it is open are shown on it.
struct DialogView: View {
    @EnvironmentObject private var app: AppModel
    let name: String

    var body: some View {
        Group {
            switch name {
            case "addTruck": AddTruckDialog()
            case "editTruck": TruckEditorDialog()
            case "import": ImportDialog()
            case "freight": FreightDialog()
            default: EmptyView()
            }
        }
        #if os(macOS)
        .frame(minWidth: 720, idealWidth: 900, minHeight: 520, idealHeight: 680)
        #endif
        .modifier(WideSheet())
        .themed()
        .overlay(alignment: .bottom) { ToastStack() }
        .alert(app.state.confirm?.title ?? "", isPresented: asking, presenting: app.state.confirm) { question in
            Button("Cancel", role: .cancel) { app.store.answer(false) }
            Button(question.confirm ?? "Confirm", role: question.destructive ? .destructive : nil) { app.store.answer(true) }
        } message: { question in
            Text(question.description ?? "")
        }
    }

    private var asking: Binding<Bool> {
        Binding(get: { app.state.confirm != nil }, set: { shown in
            if !shown && app.state.confirm != nil {
                app.store.answer(false)
            }
        })
    }
}

/// On an iPad a dialog takes the size of a page, where the system can do that: the freight table needs the width.
private struct WideSheet: ViewModifier {
    func body(content: Content) -> some View {
        #if os(iOS)
        if #available(iOS 18.0, *) {
            content.presentationSizing(.page)
        } else {
            content
        }
        #else
        content
        #endif
    }
}

/// Short messages at the bottom of the window.
struct ToastStack: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        VStack(spacing: 8) {
            ForEach(app.toasts, id: \.id) { t in
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: tone(t.kind).symbol)
                        .foregroundStyle(tone(t.kind).color)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(t.title)
                            .font(.smMedium)
                        if let d = t.description, !d.isEmpty {
                            Text(d)
                                .font(.xs)
                                .foregroundStyle(Color.faded)
                        }
                    }
                    Spacer(minLength: 0)
                }
                .padding(12)
                .frame(maxWidth: 420)
                .background(Color.popover, in: RoundedRectangle(cornerRadius: 6))
                .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Color.line).allowsHitTesting(false))
                .shadow(radius: 6, y: 2)
                .onTapGesture { app.dismiss(t) }
                .accessibilityElement(children: .combine)
            }
        }
        .padding()
        .animation(.easeOut(duration: 0.2), value: app.toasts.map(\.id))
    }

    private func tone(_ kind: String) -> Tone {
        switch kind {
        case "success": return .SUCCESS
        case "error": return .DANGER
        case "warning": return .WARNING
        case "info": return .INFO
        default: return .NEUTRAL
        }
    }
}
