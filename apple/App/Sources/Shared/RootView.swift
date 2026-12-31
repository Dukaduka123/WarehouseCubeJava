import SwiftUI
import UniformTypeIdentifiers
import WarehouseCubeKit

private let SYMBOLS: [String: String] = [
    "truck": "box.truck", "freight": "shippingbox", "pallets": "square.stack.3d.up",
    "consolidation": "arrow.triangle.merge", "planner": "square.grid.3x3.topleft.filled",
    "loading": "list.number", "results": "chart.bar.doc.horizontal"
]

/// The frame of the app: the sections at the side (a list on a phone), the chosen one beside it,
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
                RoundedRectangle(cornerRadius: 16)
                    .strokeBorder(Color.accentColor, style: StrokeStyle(lineWidth: 3, dash: [10]))
                    .overlay(Label("Drop the file to import it", systemImage: "square.and.arrow.down").font(.title3))
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 16))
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
        .preferredColorScheme(app.state.theme == "system" ? nil : app.state.theme == "dark" ? .dark : .light)
        .onChange(of: scheme) { _ in app.store.systemThemeChanged() }
    }

    private var frame: some View {
        NavigationSplitView(columnVisibility: $columns) {
            List(selection: section) {
                Section {
                    ForEach(Store.SECTIONS.a, id: \.key) { s in
                        Label(s.label, systemImage: SYMBOLS[s.key] ?? "square")
                            .tag(s.key)
                            .help(s.hint)
                    }
                }
                Section("Settings") {
                    SettingsRows()
                }
            }
            .navigationTitle("WarehouseCube")
            #if os(iOS)
            .toolbar {
                ToolbarItem(placement: .primaryAction) { FileMenu() }
            }
            #endif
            #if os(macOS)
            .navigationSplitViewColumnWidth(min: 180, ideal: 210)
            #endif
        } detail: {
            NavigationStack {
                SectionView(section: app.state.section)
                    .toolbar {
                        SaveToolbar()
                        #if os(macOS)
                        ToolbarItem(placement: .primaryAction) { FileMenu() }
                        #endif
                    }
            }
        }
    }

    /// The main screen, with the sections and the settings, is there at the start on an iPad held upright too.
    #if DEBUG
    @State private var columns: NavigationSplitViewVisibility = Look.value("SECTION") != nil ? .automatic : .all
    #else
    @State private var columns: NavigationSplitViewVisibility = .all
    #endif

    /// On a phone nothing is chosen until the user chooses, so the list of sections comes first.
    #if DEBUG
    @State private var touched = Look.value("SECTION") != nil
    #else
    @State private var touched = false
    #endif

    private var section: Binding<String?> {
        Binding(get: { touched || !narrow ? app.state.section : nil }, set: { now in
            if let s = now {
                touched = true
                app.store.setSection(s)
            } else {
                touched = false
            }
        })
    }

    private var narrow: Bool {
        #if os(iOS)
        return UIDevice.current.userInterfaceIdiom == .phone
        #else
        return false
        #endif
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
                .buttonStyle(.borderedProminent)
            } else {
                ProgressView()
                Text("Starting WarehouseCube…")
                    .foregroundStyle(.secondary)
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
                            .font(.subheadline.weight(.medium))
                        if let d = t.description, !d.isEmpty {
                            Text(d)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    Spacer(minLength: 0)
                }
                .padding(12)
                .frame(maxWidth: 420)
                .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12))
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

/// Saving, from every section.
struct SaveToolbar: ToolbarContent {
    @EnvironmentObject private var app: AppModel

    var body: some ToolbarContent {
        ToolbarItem(placement: .primaryAction) {
            Button {
                app.store.saveProject()
            } label: {
                Label(app.state.dirty ? "Save changes" : "Save", systemImage: app.state.dirty ? "square.and.arrow.down.fill" : "square.and.arrow.down")
            }
        }
    }
}

/// What is done with the load as a file, and nothing else.
struct FileMenu: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        Menu {
            Button { app.store.newProjectAction() } label: { Label("New load", systemImage: "plus") }
            Button { app.store.openProject(nil) } label: { Label("Open…", systemImage: "folder") }
            if !app.state.recent.isEmpty() {
                Menu {
                    ForEach(Array(app.state.recent.a.enumerated()), id: \.offset) { item in
                        Button(Docs.str(item.element, "name", Docs.str(item.element, "path", ""))) {
                            if let path = Docs.str(item.element, "path") {
                                app.store.openProject(path)
                            }
                        }
                    }
                } label: {
                    Label("Recent", systemImage: "clock")
                }
            }
            Divider()
            Button { app.store.saveProject() } label: { Label("Save", systemImage: "square.and.arrow.down") }
            Button { app.store.saveProject(true) } label: { Label("Save as…", systemImage: "square.and.arrow.down.on.square") }
        } label: {
            Label("File", systemImage: "folder")
        }
    }
}

/// The settings of the app, on the main screen under the sections.
struct SettingsRows: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        Picker(selection: Binding(get: { app.state.theme }, set: { app.store.setTheme($0) })) {
            Text("System").tag("system")
            Text("Light").tag("light")
            Text("Dark").tag("dark")
        } label: {
            Label("Appearance", systemImage: "circle.lefthalf.filled")
        }
        .pickerStyle(.menu)
        Picker(selection: Binding(get: { app.lengthUnit }, set: { app.store.setUnits($0, app.weightUnit) })) {
            ForEach(Storage.LENGTH_UNITS.a, id: \.self) { Text($0).tag($0) }
        } label: {
            Label("Length", systemImage: "ruler")
        }
        .pickerStyle(.menu)
        Picker(selection: Binding(get: { app.weightUnit }, set: { app.store.setUnits(app.lengthUnit, $0) })) {
            ForEach(Storage.WEIGHT_UNITS.a, id: \.self) { Text($0).tag($0) }
        } label: {
            Label("Weight", systemImage: "scalemass")
        }
        .pickerStyle(.menu)
    }
}
