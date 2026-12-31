import SwiftUI
import WarehouseCubeKit

/// Import freight from a file: the sheet, the units, which column holds what, a preview in which cells
/// with errors are corrected, and what happens to the freight that is there. (Java: `ImportDialog`.)
struct ImportDialog: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var wizard = ImportWizard()

    var body: some View {
        NavigationStack {
            content
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Color.page)
                .navigationTitle("Import freight")
                #if os(iOS)
                .navigationBarTitleDisplayMode(.inline)
                #endif
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(wizard.preview == nil ? "Close" : "Cancel") { app.store.openDialog(nil, nil as FileRef?) }
                    }
                }
        }
        .interactiveDismissDisabled()
        .onAppear { wizard.take(app.state.importFile, app.store) }
        .onChange(of: app.state.importFile.map { ObjectIdentifier($0) }) { _ in
            wizard.take(app.state.importFile, app.store)
        }
    }

    @ViewBuilder private var content: some View {
        if let preview = wizard.preview {
            if let facts = calmly({ try ImportFacts(preview, wizard, app.state) }) {
                ImportWork(wizard: wizard, facts: facts)
            } else {
                Callout(.DANGER, "This file could not be read").padding(16)
            }
        } else if let error = wizard.error {
            Callout(.DANGER, "This file could not be read", [error])
                .frame(maxWidth: 520)
                .padding(16)
        } else {
            HStack(spacing: 8) {
                ProgressView()
                Text("Reading " + (wizard.file?.name ?? "the file") + "…")
                    .foregroundStyle(.secondary)
            }
            .padding(16)
        }
    }
}

/// What the dialog shows of a preview, worked out once per state.
final class ImportFacts {
    let preview: PyDict
    let status: ImportModel.Status
    let groups: [ImportModel.Group]
    let columns: [PyDict]
    let sheets: [FreightOption]
    let lengths: [FreightOption]
    let weights: [FreightOption]
    let unitNotes: [String]
    let unitWarning: String?
    let summary: [String]
    let pills: [FreightLogic.PillText]
    let truncated: String?
    let issues: [String]
    let existing: Int
    let skipText: String?
    let commitText: String
    let emptyText: String

    init(_ preview: PyDict, _ wizard: ImportWizard, _ state: AppState) throws {
        self.preview = preview
        existing = try Docs.list(state.project, "lines").size()
        let fields: JList<PyDict> = try ImportModel.fields(preview, state.boot)
        let st: ImportModel.Status = try ImportModel.status(preview, fields, existing, wizard.append, wizard.skipInvalid,
                                                            wizard.loading, wizard.committing)
        let figures: PyDict? = try Docs.map(preview, "summary")
        status = st
        groups = ImportModel.groups(fields).a
        columns = try ImportModel.columns(preview, fields).a
        sheets = try FreightLogic.showsSheets(preview) ? FreightOption.of(FreightLogic.sheets(preview)) : []
        lengths = FreightOption.of(try FreightLogic.lengthChoices(state.boot, st))
        weights = FreightOption.of(try FreightLogic.weightChoices(preview, state.boot, st))
        unitNotes = FreightLogic.unitNotes(preview).a
        unitWarning = FreightLogic.needsUnitText(st)
        summary = try FreightLogic.summaryTexts(figures, Store.lengthUnit(state), Store.weightUnit(state)).a
        pills = try FreightLogic.summaryPills(figures).a
        truncated = try FreightLogic.truncatedText(preview)
        issues = try ImportModel.fileIssues(preview).a
        skipText = try FreightLogic.showsSkip(preview, st) ? ImportModel.skipText(figures) : nil
        commitText = try ImportModel.commitText(preview, st, wizard.skipInvalid)
        emptyText = try ImportModel.emptyText(preview, wizard.onlyProblems)
    }

    func columnHead(_ column: PyDict) -> String {
        return Docs.str(column, "label", "")
    }
}

// ---------------------------------------------------------------------- after the file was read

private struct ImportWork: View {
    @Environment(\.dynamicTypeSize) private var typeSize
    @ObservedObject var wizard: ImportWizard
    let facts: ImportFacts

    var body: some View {
        GeometryReader { room in
            if room.size.width >= 860 && room.size.height >= 480 && !typeSize.isAccessibilitySize {
                wide
            } else {
                narrow
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            ImportFoot(wizard: wizard, facts: facts)
        }
    }

    private var wide: some View {
        VStack(alignment: .leading, spacing: 12) {
            ImportUnits(wizard: wizard, facts: facts)
            HStack(alignment: .top, spacing: 12) {
                ScrollView {
                    ImportMapping(wizard: wizard, facts: facts)
                        .padding(12)
                }
                .frame(width: 290)
                .background(Color.card, in: RoundedRectangle(cornerRadius: 12))
                VStack(alignment: .leading, spacing: 8) {
                    ImportSummary(facts: facts)
                    ImportTable(wizard: wizard, facts: facts)
                    ImportUnder(wizard: wizard, facts: facts)
                }
            }
        }
        .padding(16)
    }

    private var narrow: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 12) {
                Text(Docs.str(facts.preview, "filename", ""))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                Card { ImportUnits(wizard: wizard, facts: facts) }
                ImportMappingCard(wizard: wizard, facts: facts)
                ImportSummary(facts: facts)
                ImportUnder(wizard: wizard, facts: facts)
                if wizard.rows.isEmpty {
                    Text(facts.emptyText)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                ForEach(wizard.rows) { row in
                    ImportCard(wizard: wizard, columns: facts.columns, row: row)
                }
            }
            .padding(16)
        }
    }
}

/// A named choice.
private struct ImportChoice: View {
    let name: String
    let options: [FreightOption]
    let value: String
    let missing: Bool
    let choose: (String) -> Void

    var body: some View {
        Labeled(name) {
            HStack(spacing: 6) {
                if missing {
                    Image(systemName: Tone.WARNING.symbol)
                        .foregroundStyle(Tone.WARNING.color)
                        .accessibilityLabel("Still to be chosen")
                }
                Picker(name, selection: chosen) {
                    if !options.contains(where: { $0.key == value }) {
                        Text(value.isEmpty ? "–" : value).tag(value)
                    }
                    ForEach(options) { o in
                        Text(o.label).tag(o.key)
                    }
                }
                .pickerStyle(.menu)
                .labelsHidden()
                .frame(minHeight: FreightMetrics.touch)
            }
        }
    }

    private var chosen: Binding<String> {
        Binding(get: { value }, set: { now in
            if now != value {
                choose(now)
            }
        })
    }
}

/// The sheet and the units.
private struct ImportUnits: View {
    @ObservedObject var wizard: ImportWizard
    let facts: ImportFacts

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 220), spacing: 12, alignment: .topLeading)], alignment: .leading, spacing: 10) {
                if !facts.sheets.isEmpty {
                    ImportChoice(name: "Sheet", options: facts.sheets, value: Docs.str(facts.preview, "sheet", ""), missing: false) {
                        wizard.chooseSheet($0)
                    }
                }
                ImportChoice(name: "Unit of the size columns", options: facts.lengths, value: Docs.str(facts.preview, "length_unit", ""),
                             missing: facts.status.needsLength) {
                    wizard.chooseLength($0)
                }
                ImportChoice(name: "Unit of the weight column", options: facts.weights, value: Docs.str(facts.preview, "weight_unit", ""),
                             missing: facts.status.needsWeight) {
                    wizard.chooseWeight($0)
                }
            }
            ForEach(Array(facts.unitNotes.enumerated()), id: \.offset) { item in
                Text(item.element)
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            if let warning = facts.unitWarning {
                Label(warning, systemImage: Tone.WARNING.symbol)
                    .font(.caption.weight(.medium))
            }
            if wizard.loading {
                HStack(spacing: 6) {
                    ProgressView().controlSize(.small)
                    Text("Checking…").font(.caption).foregroundStyle(.secondary)
                }
            }
        }
        .disabled(wizard.committing)
    }
}

/// Which column of the file holds what.
private struct ImportMapping: View {
    @ObservedObject var wizard: ImportWizard
    let facts: ImportFacts

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Columns")
                .font(.headline)
                .accessibilityAddTraits(.isHeader)
            ImportMappingFields(wizard: wizard, facts: facts)
        }
    }
}

/// The same where it is narrow: closed, unless a column is still missing.
private struct ImportMappingCard: View {
    @ObservedObject var wizard: ImportWizard
    let facts: ImportFacts
    @State private var open: Bool?

    var body: some View {
        Card {
            DisclosureGroup(isExpanded: expanded) {
                ImportMappingFields(wizard: wizard, facts: facts)
                    .padding(.top, 8)
            } label: {
                Text("Columns")
                    .font(.headline)
                    .foregroundStyle(.primary)
                    .frame(minHeight: FreightMetrics.touch)
            }
        }
    }

    private var expanded: Binding<Bool> {
        Binding(get: { open ?? facts.status.needMapping }, set: { open = $0 })
    }
}

private struct ImportMappingFields: View {
    @ObservedObject var wizard: ImportWizard
    let facts: ImportFacts

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("Which column of the file holds what. Suggested from the headers.")
                .font(.caption)
                .foregroundStyle(.secondary)
            ForEach(Array(facts.groups.enumerated()), id: \.offset) { item in
                Text(item.element.name)
                    .font(.subheadline.weight(.semibold))
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 200), spacing: 12, alignment: .topLeading)], alignment: .leading, spacing: 8) {
                    ForEach(Array(item.element.fields.a.enumerated()), id: \.offset) { field in
                        choice(field.element)
                    }
                }
            }
        }
        .disabled(wizard.committing)
    }

    private func choice(_ field: PyDict) -> some View {
        let options: [FreightOption] = FreightOption.of(calm(JList<TruckModel.Choice>()) { try FreightLogic.columnChoices(facts.preview, field) })
        let value: String = calm("") { try FreightLogic.columnOf(facts.preview, field) }
        let lacks: Bool = calm(false) { try FreightLogic.lacksColumn(facts.preview, field) }
        return ImportChoice(name: FreightLogic.fieldLabel(field), options: options, value: value, missing: lacks) { column in
            wizard.chooseColumn(Docs.str(field, "key", ""), column)
        }
    }
}

/// What the file holds, or what is needed before its rows can be read.
private struct ImportSummary: View {
    let facts: ImportFacts

    var body: some View {
        if facts.status.ready {
            VStack(alignment: .leading, spacing: 8) {
                Text(facts.summary.joined(separator: " · "))
                    .font(.subheadline)
                    .monospacedDigit()
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 130), spacing: 6, alignment: .leading)], alignment: .leading, spacing: 6) {
                    ForEach(Array(facts.pills.enumerated()), id: \.offset) { item in
                        Pill(item.element.text, item.element.tone)
                    }
                }
            }
        } else {
            Callout(.WARNING, FreightLogic.NEEDS_TITLE, [facts.status.why ?? ""])
        }
    }
}

/// The filter of the preview, and what is to say about the file as a whole.
private struct ImportUnder: View {
    @ObservedObject var wizard: ImportWizard
    let facts: ImportFacts

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Toggle("Show only rows with problems", isOn: $wizard.onlyProblems)
                .font(.subheadline)
                .fixedSize(horizontal: false, vertical: true)
            if let words = facts.truncated {
                Text(words).font(.caption).foregroundStyle(.secondary)
            }
            ForEach(Array(facts.issues.enumerated()), id: \.offset) { item in
                Label(item.element, systemImage: Tone.WARNING.symbol).font(.caption)
            }
        }
    }
}

/// What happens to the freight that is there, the rows with errors, and the button that imports.
private struct ImportFoot: View {
    @ObservedObject var wizard: ImportWizard
    let facts: ImportFacts

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Divider()
            VStack(alignment: .leading, spacing: 8) {
                if let error = wizard.error {
                    Callout(.DANGER, "", [error])
                }
                if facts.existing > 0 {
                    existing
                }
                if let words = facts.skipText {
                    Toggle(words, isOn: $wizard.skipInvalid).font(.subheadline)
                }
                if let why = FreightLogic.whyText(facts.status) ?? FreightLogic.mappingText(facts.status), !why.isEmpty {
                    Label(why, systemImage: Tone.WARNING.symbol).font(.caption)
                }
                HStack(spacing: 10) {
                    Spacer(minLength: 0)
                    if wizard.committing {
                        ProgressView().controlSize(.small)
                    }
                    Button {
                        wizard.commit()
                    } label: {
                        Text(facts.commitText).frame(minHeight: FreightMetrics.touch - 12)
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(!facts.status.canImport)
                }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 12)
            .disabled(wizard.committing)
        }
        .background(.bar)
    }

    private var existing: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(ImportModel.existingText(facts.existing))
                .font(.subheadline)
                .foregroundStyle(.secondary)
            HStack(spacing: 16) {
                radio("Replace", false)
                radio("Add to it / update", true)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("What happens to the freight that is already in the project")
    }

    private func radio(_ words: String, _ adds: Bool) -> some View {
        let on: Bool = wizard.append == adds
        return Button {
            wizard.append = adds
        } label: {
            Label(words, systemImage: on ? "largecircle.fill.circle" : "circle")
                .font(.subheadline)
                .frame(minHeight: FreightMetrics.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}
