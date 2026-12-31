import SwiftUI
import WarehouseCubeKit

/// The mark of the program: a cube of boxes, drawn on a 32 by 32 grid.
struct LogoMark: View {
    var size: CGFloat = 28

    private static let faces: [(String, [(CGFloat, CGFloat)])] = [
        ("#1c64d0", [(4, 10.2), (15.2, 16.6), (15.2, 29), (4, 22.6)]),
        ("#12438f", [(28, 10.2), (16.8, 16.6), (16.8, 29), (28, 22.6)]),
        ("#5b9bf0", [(16, 3.4), (27.2, 9.8), (21.6, 13), (10.4, 6.6)]),
        ("#5b9bf0", [(9.2, 7.3), (14.8, 10.5), (9.2, 13.7), (3.6, 10.5)]),
        ("#ffd400", [(16, 11.2), (21.6, 14.4), (16, 17.6), (10.4, 14.4)])
    ]

    var body: some View {
        Canvas { g, room in
            let k: CGFloat = room.width / 32
            for face in LogoMark.faces {
                var shape = Path()
                shape.addLines(face.1.map { CGPoint(x: $0.0 * k, y: $0.1 * k) })
                shape.closeSubpath()
                g.fill(shape, with: .color(Color(hex: face.0)))
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/// The top bar of the desktop program: the mark, the name of the load and whether it is saved, what
/// is done with the file, the units and the theme. On a phone it takes two rows.
struct TopBar: View {
    @EnvironmentObject private var app: AppModel
    let wide: Bool

    var body: some View {
        VStack(spacing: 0) {
            if wide {
                HStack(spacing: 8) {
                    brand
                    Rectangle().fill(Color.line).frame(width: 1, height: 24)
                    ProjectName(stored: name)
                        .frame(maxWidth: 260)
                    SavedNote()
                    Spacer(minLength: 8)
                    actions
                }
                .frame(minHeight: 52)
            } else {
                HStack(spacing: 4) {
                    brand
                    Spacer(minLength: 4)
                    actions
                }
                .frame(minHeight: 48)
                HStack(spacing: 8) {
                    ProjectName(stored: name)
                    SavedNote()
                }
                .frame(minHeight: 34)
            }
        }
        .padding(.horizontal, 12)
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        .background(Color.card.ignoresSafeArea(edges: [.top, .horizontal]))
        .overlay(alignment: .bottom) { Rectangle().fill(Color.line).frame(height: 1) }
    }

    private var name: String {
        Docs.str(app.state.project, "name", "")
    }

    private var brand: some View {
        HStack(spacing: 8) {
            LogoMark()
            (Text("Warehouse").foregroundColor(Color.ink) + Text("Cube").foregroundColor(Color.brand))
                .font(.heading)
                .lineLimit(1)
                .fixedSize()
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("WarehouseCube")
    }

    @ViewBuilder private var actions: some View {
        FileMenu(words: wide)
        SaveButton(words: wide)
        UnitsMenu()
        ThemeMenu()
    }
}

/// The name of the load: looks like text until it is typed in.
private struct ProjectName: View {
    @EnvironmentObject private var app: AppModel
    let stored: String
    @State private var text = ""
    @FocusState private var focused: Bool

    var body: some View {
        TextField("Name of the load", text: $text)
            .textFieldStyle(.plain)
            .font(.smMedium)
            .foregroundStyle(Color.ink)
            .focused($focused)
            .submitLabel(.done)
            .padding(.horizontal, 6)
            .frame(minHeight: 28)
            .overlay(RoundedRectangle(cornerRadius: 5).strokeBorder(focused ? Color.brand : Color.clear).allowsHitTesting(false))
            .padding(.leading, -6)
            .onAppear { text = stored }
            .onChange(of: stored) { now in
                if !focused {
                    text = now
                }
            }
            .onChange(of: focused) { now in
                if !now {
                    commit()
                }
            }
            .accessibilityLabel("Name of the load")
    }

    private func commit() {
        let typed: String = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let next: String = typed.isEmpty ? "Untitled load" : typed
        text = next
        if next != stored {
            app.store.setName(next)
        }
    }
}

/// Whether what is on screen is also in a file, or what is being worked on.
private struct SavedNote: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        if let busy = app.state.busy, !busy.isEmpty {
            HStack(spacing: 6) {
                ProgressView().controlSize(.small)
                Text(busy).foregroundStyle(Color.faded)
            }
            .font(.xs)
            .lineLimit(1)
        } else if app.state.dirty {
            Text("● Unsaved changes")
                .font(.xsMedium)
                .foregroundStyle(Tone.WARNING.color)
                .lineLimit(1)
                .fixedSize()
        } else if app.state.path != nil {
            Text("Saved")
                .font(.xs)
                .foregroundStyle(Color.faded)
        }
    }
}

/// The face of a button in the top bar.
private struct BarFace: View {
    let symbol: String
    var words: String?
    var filled: Bool = false

    var body: some View {
        HStack(spacing: 6) {
            Image(systemName: symbol)
                .font(.system(size: 15, weight: .medium))
            if let w = words {
                Text(w).font(.smMedium).lineLimit(1).fixedSize()
            }
        }
        .foregroundStyle(filled ? Color.white : Color.ink)
        .padding(.horizontal, words == nil ? 0 : 10)
        .frame(minWidth: 34, minHeight: 38)
        .background(filled ? Color.brand : Color.clear, in: RoundedRectangle(cornerRadius: 6))
        .contentShape(Rectangle())
    }
}

/// What is done with the load as a file, and nothing else.
struct FileMenu: View {
    @EnvironmentObject private var app: AppModel
    let words: Bool

    var body: some View {
        Menu {
            Button { app.store.newProjectAction() } label: { Label("New", systemImage: "doc.badge.plus") }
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
                    Label("Recent projects", systemImage: "clock")
                }
            }
            #if os(iOS)
            Button { TestLoads.open(app.store) } label: { Label("Open a test load", systemImage: "shippingbox") }
            #endif
            Divider()
            Button { app.store.saveProject(true) } label: { Label("Save as…", systemImage: "square.and.arrow.down.on.square") }
        } label: {
            BarFace(symbol: "folder", words: words ? "File" : nil)
        }
        .themedMenu()
        .accessibilityLabel("File")
    }
}

/// Save. Blue while there is something to save, as on the desktop.
private struct SaveButton: View {
    @EnvironmentObject private var app: AppModel
    let words: Bool

    var body: some View {
        Button { app.store.saveProject() } label: {
            BarFace(symbol: "square.and.arrow.down", words: words ? "Save" : nil, filled: app.state.dirty)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(app.state.dirty ? "Save changes" : "Save")
    }
}

/// How sizes and weights are shown and typed.
private struct UnitsMenu: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        Menu {
            Button("Imperial (in · lb)") { app.store.setUnits("in", "lb") }
            Button("Metric (cm · kg)") { app.store.setUnits("cm", "kg") }
            Divider()
            Picker("Length", selection: Binding(get: { app.lengthUnit }, set: { app.store.setUnits($0, app.weightUnit) })) {
                ForEach(Units.LENGTH_UNITS.a, id: \.key) { Text($0.label + " (" + $0.key + ")").tag($0.key) }
            }
            .pickerStyle(.menu)
            Picker("Weight", selection: Binding(get: { app.weightUnit }, set: { app.store.setUnits(app.lengthUnit, $0) })) {
                ForEach(Units.WEIGHT_UNITS.a, id: \.key) { Text($0.label + " (" + $0.key + ")").tag($0.key) }
            }
            .pickerStyle(.menu)
        } label: {
            HStack(spacing: 5) {
                Text(app.lengthUnit + " · " + app.weightUnit)
                    .font(.smMedium)
                    .lineLimit(1)
                    .fixedSize()
                Image(systemName: "chevron.down")
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundStyle(Color.faded)
            }
            .foregroundStyle(Color.ink)
            .padding(.horizontal, 9)
            .frame(minHeight: 32)
            .background(Color.field, in: RoundedRectangle(cornerRadius: 6))
            .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Color.fieldLine))
            .contentShape(Rectangle())
        }
        .themedMenu()
        .accessibilityLabel("Units: " + app.lengthUnit + " and " + app.weightUnit + ". Change units")
    }
}

/// Light, dark, or as the device is set.
private struct ThemeMenu: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        Menu {
            Picker("Appearance", selection: Binding(get: { app.state.theme }, set: { app.store.setTheme($0) })) {
                Label("Light", systemImage: "sun.max").tag("light")
                Label("Dark", systemImage: "moon").tag("dark")
                Label("As the device", systemImage: "circle.lefthalf.filled").tag("system")
            }
            .pickerStyle(.inline)
        } label: {
            BarFace(symbol: app.state.resolvedTheme == "dark" ? "moon" : "sun.max")
        }
        .themedMenu()
        .accessibilityLabel("Light or dark")
    }
}

private extension View {
    /// A menu whose label is drawn as it is given.
    func themedMenu() -> some View {
        self
            .menuStyle(.borderlessButton)
            .menuIndicator(.hidden)
            .fixedSize()
    }
}

// ---------------------------------------------------------------------- the sections

/// The row of sections. It scrolls where it does not fit, and keeps the chosen one in view.
struct SectionTabs: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 2) {
                    ForEach(Store.SECTIONS.a, id: \.key) { s in
                        tab(s.key, s.label, s.hint)
                            .id(s.key)
                    }
                }
                .padding(.horizontal, 8)
            }
            .onAppear { proxy.scrollTo(app.state.section, anchor: .center) }
            .onChange(of: app.state.section) { now in
                withAnimation(.easeOut(duration: 0.2)) { proxy.scrollTo(now, anchor: .center) }
            }
        }
        .frame(height: SectionTabs.height)
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        .background(Color.card.ignoresSafeArea(edges: .horizontal))
        .overlay(alignment: .bottom) { Rectangle().fill(Color.line).frame(height: 1).allowsHitTesting(false) }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Sections")
    }

    #if os(iOS)
    private static let height: CGFloat = 44
    #else
    private static let height: CGFloat = 40
    #endif

    private func tab(_ key: String, _ label: String, _ hint: String) -> some View {
        let on: Bool = app.state.section == key
        let note: (String, Bool)? = badge(key)
        return Button {
            app.store.setSection(key)
        } label: {
            HStack(spacing: 6) {
                Text(label)
                    .font(.smMedium)
                    .foregroundStyle(on ? Color.ink : Color.faded)
                if let n = note {
                    Text(n.0)
                        .font(.xxsMedium)
                        .foregroundStyle(n.1 ? Tone.WARNING.color : Color.faded)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 1)
                        .background(n.1 ? Tone.WARNING.wash : Color.quiet, in: RoundedRectangle(cornerRadius: 4))
                }
            }
            .fixedSize()
            .padding(.horizontal, 12)
            .frame(height: SectionTabs.height)
            .overlay(alignment: .bottom) {
                Capsule()
                    .fill(on ? Color.brand : Color.clear)
                    .frame(height: 2)
                    .padding(.horizontal, 8)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .help(hint)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    /// What a section has to say in the row: how many pallets, open consolidations, a plan that waits. True: it is a warning.
    private func badge(_ key: String) -> (String, Bool)? {
        let project: PyDict = app.state.project
        switch key {
        case "pallets":
            let n: Int = calm(0) { try Docs.list(project, "pallets").size() }
            return n > 0 ? (String(n), false) : nil
        case "consolidation":
            let open: Int = calm(0) {
                try Docs.maps(project, "consolidations").a.filter {
                    let status: String? = Docs.str($0, "status")
                    return status == "proposed" || status == "approved"
                }.count
            }
            return open > 0 ? (String(open), false) : nil
        case "planner":
            let load: PyDict? = calmly { try Docs.map(project, "load") }
            if Vals.truthy(load, "pending") {
                return ("new plan", true)
            }
            let review: PyDict? = calmly { try Docs.map(app.state.wh, "review") }
            return Vals.truthy(review, "needs_review") && Vals.truthy(load, "plan") ? ("review", true) : nil
        default:
            return nil
        }
    }
}
