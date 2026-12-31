import SwiftUI
import WarehouseCubeKit

// What the Freight section, the freight list and the import dialog share.

/// What a freight line is called: its SKU and its name, or its place in the list. (Java: `PhoneLink.lineTitle`.)
enum FreightNaming {
    static func title(_ lines: JList<PyDict>, _ line: PyDict) -> String {
        let sku: String = Js.trim(Docs.str(line, "sku", ""))
        var name: String = Js.trim(Docs.str(line, "name", ""))
        if name.isEmpty {
            name = Js.trim(Docs.str(line, "description", ""))
        }
        if name == sku {
            name = ""                                      // an import without names puts the SKU there: said once
        }
        if name.count > 60 {
            name = String(name.prefix(60)) + "…"
        }
        if !sku.isEmpty && !name.isEmpty {
            return sku + " · " + name
        }
        if !sku.isEmpty || !name.isEmpty {
            return sku.isEmpty ? name : sku
        }
        let at: Int = lines.a.firstIndex { $0 === line } ?? -1
        return "freight line " + String(at + 1)
    }
}

/// Opens the freight list with a new line in it, ready to be filled in.
enum FreightOpening {
    /// The line the freight list goes to when it opens; it takes it from here once.
    static var lineId: String?

    static func addLine(_ store: Store) {
        let line: PyDict = Project.newLine()
        store.addLine(line)
        lineId = Docs.str(line, "id")
        store.openDialog("freight")
    }
}

/// A choice of a menu.
struct FreightOption: Identifiable {
    let id: Int
    let key: String
    let label: String

    static func of(_ filters: JList<FreightColumns.FilterOption>) -> [FreightOption] {
        return filters.a.enumerated().map { FreightOption(id: $0.offset, key: $0.element.key, label: $0.element.label) }
    }

    static func of(_ choices: JList<TruckModel.Choice>) -> [FreightOption] {
        return choices.a.enumerated().map { FreightOption(id: $0.offset, key: $0.element.value, label: $0.element.label) }
    }

    static func of(_ keys: JList<String>) -> [FreightOption] {
        return keys.a.enumerated().map { FreightOption(id: $0.offset, key: $0.element, label: $0.element) }
    }

    /// The freight types the program knows.
    static func types(_ boot: PyDict?) -> [FreightOption] {
        let options: JList<JList<String>> = calm(JList<JList<String>>()) { try FreightRows.typeOptions(boot) }
        return options.a.enumerated().map { FreightOption(id: $0.offset, key: $0.element.get(0), label: $0.element.get(1)) }
    }

    static let rotations: [FreightOption] = Format.ROTATION_LABEL.entrySet().enumerated().map {
        FreightOption(id: $0.offset, key: $0.element.key, label: $0.element.value)
    }
}

/// A search field with its sign and a way to empty it.
struct FreightSearchField: View {
    let prompt: String
    @Binding var text: String

    var body: some View {
        HStack(spacing: 6) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
            TextField(prompt, text: $text)
                .textFieldStyle(.plain)
                .autocorrectionDisabled()
                #if os(iOS)
                .textInputAutocapitalization(.never)
                #endif
                .accessibilityLabel(prompt)
            if !text.isEmpty {
                Button {
                    text = ""
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Clear the search")
            }
        }
        .padding(.horizontal, 10)
        .frame(minHeight: FreightMetrics.touch)
        .background(Color.secondary.opacity(0.12), in: RoundedRectangle(cornerRadius: 8))
    }
}

/// Sizes that differ between fingers and a mouse.
enum FreightMetrics {
    #if os(iOS)
    static let touch: CGFloat = 44
    static let tableRow: CGFloat = 44
    #else
    static let touch: CGFloat = 28
    static let tableRow: CGFloat = 30
    #endif
}

/// A check in a list, big enough for a finger.
struct FreightCheck: View {
    let on: Bool
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: on ? "checkmark.square.fill" : "square")
                .imageScale(.large)
                .foregroundStyle(on ? Color.accentColor : Color.secondary)
                .frame(minWidth: 32, minHeight: FreightMetrics.touch)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
        .accessibilityValue(on ? "Selected" : "Not selected")
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

extension View {
    /// The keyboard for numbers that still has a return key and a minus sign.
    @ViewBuilder func freightKeyboard(_ numeric: Bool) -> some View {
        #if os(iOS)
        self.keyboardType(numeric ? .numbersAndPunctuation : .default)
        #else
        self
        #endif
    }
}
