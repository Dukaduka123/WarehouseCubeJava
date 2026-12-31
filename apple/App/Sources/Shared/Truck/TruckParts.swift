import SwiftUI
import WarehouseCubeKit

// Pieces of the Truck section that its panels and dialogs share.

/// Keeps what was worked out from some objects of the state until one of them is another object.
/// Playing the loading sequence or a running job makes many states; freight lists are long.
final class TruckMemo<V> {
    private var objects: [AnyObject?] = []
    private var words: String = ""
    private var value: V?

    func get(_ objects: [AnyObject?], _ words: String, _ make: () -> V) -> V {
        if let v = value, words == self.words, same(objects) {
            return v
        }
        let made: V = make()
        self.objects = objects
        self.words = words
        self.value = made
        return made
    }

    private func same(_ other: [AnyObject?]) -> Bool {
        if other.count != objects.count {
            return false
        }
        for i in 0..<other.count where other[i] !== objects[i] {
            return false
        }
        return true
    }
}

/// The object under a key of a document, to tell whether it is still the same one.
func truckObject(_ doc: PyDict?, _ key: String) -> AnyObject? {
    guard let v = jValue(doc?.get(key)) else {
        return nil
    }
    return v as AnyObject
}

/// The records under a key; none when the document is not what it should be.
func truckMaps(_ doc: PyDict?, _ key: String) -> JList<PyDict> {
    return calm(JList<PyDict>()) { try Docs.maps(doc, key) }
}

/// A binding for a switch or a choice: shows `now` and reports only a real change.
func truckBinding<T: Equatable>(_ now: T, _ change: @escaping (T) -> Void) -> Binding<T> {
    return Binding<T>(get: { now }, set: { next in
        if next != now {
            change(next)
        }
    })
}

enum TruckSize {
    /// The least height of something to press.
    static var touch: CGFloat {
        #if os(iOS)
        return 44
        #else
        return 26
        #endif
    }

    /// The least height of the words in a button that has its own margins.
    static var label: CGFloat {
        #if os(iOS)
        return 30
        #else
        return 20
        #endif
    }
}

/// A button as wide as its place.
struct TruckWideButton: View {
    let title: String
    let symbol: String?
    var prominent: Bool = false
    let action: () -> Void

    var body: some View {
        if prominent {
            button.buttonStyle(.borderedProminent)
        } else {
            button.buttonStyle(.bordered)
        }
    }

    private var button: some View {
        Button(action: action) {
            words
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity, minHeight: TruckSize.label)
        }
    }

    @ViewBuilder private var words: some View {
        if let s = symbol {
            Label(title, systemImage: s)
        } else {
            Text(title)
        }
    }
}

/// Small grey words.
struct TruckNote: View {
    let words: String

    init(_ words: String) {
        self.words = words
    }

    var body: some View {
        Text(words)
            .font(.caption)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// The mark of a choice: filled when it is the chosen one.
struct TruckRadio: View {
    let on: Bool

    var body: some View {
        Image(systemName: on ? "largecircle.fill.circle" : "circle")
            .foregroundStyle(on ? Color.accentColor : Color.secondary)
            .accessibilityHidden(true)
    }
}

/// A share of a whole as a bar.
struct TruckMeter: View {
    let label: String
    let value: Double?
    let color: Color

    var body: some View {
        ProgressView(value: share)
            .tint(color)
            .accessibilityLabel(label)
    }

    private var share: Double {
        guard let v = value, v.isFinite else {
            return 0
        }
        return Swift.min(1, Swift.max(0, v))
    }
}

/// A number of a document, shown and typed in the user's unit. Every key is judged at once; a new
/// value is reported only when the text means another number than the stored one.
struct TruckNumberField: View {
    @EnvironmentObject private var app: AppModel
    @State private var text: String = ""
    @State private var problem: String? = nil
    /// The value reported last: the text that made it stays while it is typed.
    @State private var own: Double? = nil
    @FocusState private var focused: Bool

    private let field: TruckLogic.NumberField
    private let value: Double?
    private let hint: String?
    private let error: String?
    private let placeholder: String?
    private let change: (Double?) -> Void

    init(_ field: TruckLogic.NumberField, _ value: Double?, hint: String? = nil, error: String? = nil, placeholder: String? = nil,
         _ change: @escaping (Double?) -> Void) {
        self.field = field
        self.value = value
        self.hint = hint
        self.error = error
        self.placeholder = placeholder
        self.change = change
    }

    var body: some View {
        Labeled(field.label, hint: hint, problem: error ?? problem) {
            HStack(spacing: 6) {
                input
                if !unit.isEmpty {
                    Text(unit)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .accessibilityHidden(true)
                }
            }
        }
    }

    private var input: some View {
        TextField(placeholder ?? field.placeholder ?? "", text: typing)
            .focused($focused)
            .textFieldStyle(.roundedBorder)
            .monospacedDigit()
            #if os(iOS)
            .keyboardType(.numbersAndPunctuation)
            #endif
            .submitLabel(.done)
            .accessibilityLabel(unit.isEmpty ? field.label : field.label + ", " + unit)
            .onAppear {
                if problem == nil {
                    text = shown(value)
                }
            }
            .onChange(of: value) { now in
                if focused && (now ?? 0) == (own ?? 0) {
                    return
                }
                text = shown(now)
                problem = nil
            }
            .onChange(of: unit) { _ in
                text = shown(value)
                problem = nil
            }
            .onChange(of: focused) { now in
                if !now && problem == nil {
                    text = shown(value)
                }
            }
    }

    private var unit: String {
        return TruckLogic.unitText(field.quantity, app.lengthUnit, app.weightUnit)
    }

    private var typing: Binding<String> {
        Binding<String>(get: { text }, set: { next in take(next) })
    }

    private func shown(_ v: Double?) -> String {
        return calm("") { try TruckLogic.numberText(v, field.quantity, app.lengthUnit, app.weightUnit) }
    }

    private func take(_ next: String) {
        if next == text {
            return
        }
        text = next
        let read: TruckLogic.Typed? = calmly { try TruckLogic.typed(field, next, value, app.lengthUnit, app.weightUnit) }
        guard let t = read else {
            return
        }
        problem = t.problem
        if t.changed && !(t.value == nil && value == nil) {
            own = t.value
            change(t.value)
        }
    }
}
