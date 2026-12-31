import SwiftUI
import WarehouseCubeKit

// The building blocks the screens share. They look the same everywhere and say nothing by colour alone.

extension Tone {
    /// Words and marks of this tone.
    var color: Color {
        switch self {
        case .NEUTRAL: return Color.faded
        case .INFO: return Color.ink
        case .SUCCESS: return Tone.success
        case .WARNING: return Tone.warning
        case .DANGER: return Tone.danger
        }
    }

    private static let success = Color.duo("#15803d", "#4cc38a")
    private static let warning = Color.duo("#7a4f00", "#f2b53a")
    private static let danger = Color.duo("#b3261e", "#f0807f")

    /// The ground behind a message of this tone.
    var wash: Color {
        switch self {
        case .NEUTRAL: return Color.quiet
        case .INFO: return Color.card
        case .SUCCESS: return Tone.successWash
        case .WARNING: return Tone.warningWash
        case .DANGER: return Tone.dangerWash
        }
    }

    /// The hairline around it: a tone with a colour of its own needs none.
    var edge: Color {
        return self == .NEUTRAL || self == .INFO ? Color.line : Color.clear
    }

    private static let successWash = Color.themed(Color(hex: "#16a34a"), 0.10, dark: "#3fae6f", 0.14)
    private static let warningWash = Color.themed(Color(hex: "#f2a90f"), 0.15, dark: "#f2a90f", 0.17)
    private static let dangerWash = Color.themed(Color(hex: "#dc2626"), 0.10, dark: "#e5484d", 0.14)

    var symbol: String {
        switch self {
        case .NEUTRAL: return "circle"
        case .INFO: return "info.circle"
        case .SUCCESS: return "checkmark.circle"
        case .WARNING: return "exclamationmark.triangle"
        case .DANGER: return "xmark.octagon"
        }
    }
}

extension Color {
    /// A colour of the logic, "#rrggbb".
    init(hex: String) {
        let digits = hex.hasPrefix("#") ? String(hex.dropFirst()) : hex
        let v = UInt32(digits.prefix(6), radix: 16) ?? 0x808080
        self.init(red: Double((v >> 16) & 255) / 255, green: Double((v >> 8) & 255) / 255, blue: Double(v & 255) / 255)
    }

    /// One colour in the light theme and another, "#rrggbb", in the dark one.
    static func themed(_ light: Color, _ lightOpacity: Double = 1, dark: String, _ darkOpacity: Double = 1) -> Color {
        let bright = light.opacity(lightOpacity)
        let dim = Color(hex: dark).opacity(darkOpacity)
        #if os(iOS)
        return Color(uiColor: UIColor { traits in
            UIColor(traits.userInterfaceStyle == .dark ? dim : bright).resolvedColor(with: traits)
        })
        #else
        return Color(nsColor: NSColor(name: nil) { look in
            NSColor(look.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua ? dim : bright)
        })
        #endif
    }
}

/// A short state in a coloured box, with the icon of its tone.
struct Pill: View {
    let text: String
    let tone: Tone

    init(_ text: String, _ tone: Tone = .NEUTRAL) {
        self.text = text
        self.tone = tone
    }

    var body: some View {
        HStack(spacing: 4) {
            if tone != .NEUTRAL {
                Image(systemName: tone.symbol)
                    .imageScale(.small)
            }
            Text(text)
        }
        .font(.xsMedium)
        .foregroundStyle(tone.color)
        .padding(.horizontal, 6)
        .padding(.vertical, 4)
        .background(tone.wash, in: RoundedRectangle(cornerRadius: 4))
        .overlay(RoundedRectangle(cornerRadius: 4).strokeBorder(tone.edge))
        .accessibilityElement(children: .combine)
    }
}

/// A message in the page: what is wrong or what to know, and what can be done about it.
struct Callout<Actions: View>: View {
    let tone: Tone
    let title: String
    let words: [String]
    let actions: Actions

    init(_ tone: Tone, _ title: String, _ words: [String] = [], @ViewBuilder actions: () -> Actions) {
        self.tone = tone
        self.title = title
        self.words = words
        self.actions = actions()
    }

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: tone.symbol)
                .foregroundStyle(tone.color)
            VStack(alignment: .leading, spacing: 4) {
                if !title.isEmpty {
                    Text(title)
                        .font(.smMedium)
                }
                ForEach(Array(words.enumerated()), id: \.offset) { item in
                    Text(item.element)
                        .font(.sm)
                        .foregroundStyle(Color.faded)
                }
                actions
            }
            Spacer(minLength: 0)
        }
        .fixedSize(horizontal: false, vertical: true)
        .padding(12)
        .background(tone.wash, in: RoundedRectangle(cornerRadius: 5))
        .overlay(RoundedRectangle(cornerRadius: 5).strokeBorder(tone.edge).allowsHitTesting(false))
    }
}

extension Callout where Actions == EmptyView {
    init(_ tone: Tone, _ title: String, _ words: [String] = []) {
        self.init(tone, title, words) { EmptyView() }
    }
}

/// A titled card.
struct Card<Content: View>: View {
    @Environment(\.flatCards) private var flat: Bool
    let title: String?
    let content: Content

    init(_ title: String? = nil, @ViewBuilder content: () -> Content) {
        self.title = title
        self.content = content()
    }

    var body: some View {
        if flat {
            inside
                .padding(.bottom, 14)
                .overlay(alignment: .bottom) {
                    // from edge to edge of the panel
                    Rectangle()
                        .fill(Color.line)
                        .frame(height: 1)
                        .padding(.horizontal, -12)
                }
        } else {
            inside
                .padding(14)
                .panel()
        }
    }

    private var inside: some View {
        VStack(alignment: .leading, spacing: 12) {
            if let t = title {
                Text(t)
                    .font(.heading)
                    .accessibilityAddTraits(.isHeader)
            }
            content
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// One line of a list of facts: a name, a value and perhaps a note.
struct FactItem: Identifiable {
    let id: Int
    let name: String
    let value: String
    let note: String?
    let tone: Tone?

    init(_ id: Int, _ name: String, _ value: String, _ note: String? = nil, _ tone: Tone? = nil) {
        self.id = id
        self.name = name
        self.value = value
        self.note = note
        self.tone = tone
    }

    static func of(_ facts: JList<TruckLogic.Fact>) -> [FactItem] {
        return facts.a.enumerated().map { FactItem($0.offset, $0.element.name, $0.element.value, $0.element.note, $0.element.tone) }
    }

    static func of(_ facts: JList<PalletsLogic.Fact>) -> [FactItem] {
        return facts.a.enumerated().map { FactItem($0.offset, $0.element.key, $0.element.value, $0.element.note, $0.element.warning ? .WARNING : nil) }
    }
}

struct FactList: View {
    let facts: [FactItem]

    init(_ facts: [FactItem]) {
        self.facts = facts
    }

    var body: some View {
        VStack(spacing: 8) {
            ForEach(facts) { f in
                VStack(alignment: .leading, spacing: 2) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(f.name)
                            .foregroundStyle(Color.faded)
                        Spacer(minLength: 12)
                        if let t = f.tone, t != .NEUTRAL {
                            Image(systemName: t.symbol)
                                .foregroundStyle(t.color)
                                .imageScale(.small)
                        }
                        Text(f.value)
                            .monospacedDigit()
                            .multilineTextAlignment(.trailing)
                    }
                    if let note = f.note, !note.isEmpty {
                        Text(note)
                            .font(.xs)
                            .foregroundStyle(Color.faded)
                    }
                }
                .font(.sm)
                .accessibilityElement(children: .combine)
            }
        }
    }
}

/// A big figure with its name, for summaries.
struct FigureTile: View {
    let label: String
    let value: String
    let note: String?
    let tone: Tone?

    init(_ label: String, _ value: String, _ note: String? = nil, _ tone: Tone? = nil) {
        self.label = label
        self.value = value
        self.note = note
        self.tone = tone
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label)
                .font(.xs)
                .foregroundStyle(Color.faded)
            HStack(spacing: 6) {
                if let t = tone, t != .NEUTRAL {
                    Image(systemName: t.symbol)
                        .foregroundStyle(t.color)
                }
                Text(value)
                    .font(.lgMedium)
                    .foregroundStyle(tone?.color ?? Color.ink)
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
            }
            if let n = note, !n.isEmpty {
                Text(n)
                    .font(.xs)
                    .foregroundStyle(Color.faded)
            }
        }
        // as tall as the tallest of its row
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .padding(12)
        .panel()
        .accessibilityElement(children: .combine)
    }
}

/// Tiles beside each other, as many as fit.
struct TileGrid<Content: View>: View {
    let minimum: CGFloat
    let content: Content

    init(_ minimum: CGFloat = 150, @ViewBuilder content: () -> Content) {
        self.minimum = minimum
        self.content = content()
    }

    var body: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: minimum), spacing: 10, alignment: .top)], alignment: .leading, spacing: 10) {
            content
        }
    }
}

/// What a place says when there is nothing in it yet.
struct EmptyNote<Actions: View>: View {
    let symbol: String
    let title: String
    let words: [String]
    let actions: Actions

    init(_ symbol: String, _ title: String, _ words: [String] = [], @ViewBuilder actions: () -> Actions) {
        self.symbol = symbol
        self.title = title
        self.words = words
        self.actions = actions()
    }

    var body: some View {
        VStack(spacing: 10) {
            Image(systemName: symbol)
                .font(.system(size: 36))
                .foregroundStyle(Color.faded)
            Text(title)
                .font(.heading)
            ForEach(Array(words.enumerated()), id: \.offset) { item in
                Text(item.element)
                    .font(.sm)
                    .foregroundStyle(Color.faded)
                    .multilineTextAlignment(.center)
            }
            actions
        }
        .frame(maxWidth: 440)
        .frame(maxWidth: .infinity)
        .padding(24)
    }
}

extension EmptyNote where Actions == EmptyView {
    init(_ symbol: String, _ title: String, _ words: [String] = []) {
        self.init(symbol, title, words) { EmptyView() }
    }
}

/// A text field that hands over its text when the user leaves it or presses return, not at every
/// key. While nobody types in it, it shows what is stored.
struct CommitField: View {
    let title: String
    let stored: String
    let decimal: Bool
    let commit: (String) -> Void

    @State private var text = ""
    @FocusState private var focused: Bool

    init(_ title: String, _ stored: String, decimal: Bool = false, _ commit: @escaping (String) -> Void) {
        self.title = title
        self.stored = stored
        self.decimal = decimal
        self.commit = commit
    }

    var body: some View {
        TextField(title, text: $text)
            .focused($focused)
            .textFieldStyle(ThemeField())
            #if os(iOS)
            .keyboardType(decimal ? .numbersAndPunctuation : .default)
            #endif
            .multilineTextAlignment(decimal ? .trailing : .leading)
            .onAppear { text = stored }
            .onChange(of: stored) { now in
                if !focused {
                    text = now
                }
            }
            .onChange(of: focused) { now in
                if !now {
                    hand()
                }
            }
            .onSubmit { hand() }
            .accessibilityLabel(title)
    }

    private func hand() {
        if text != stored {
            commit(text)
        }
        // what was refused goes back to what is stored
        DispatchQueue.main.async {
            if !focused {
                text = stored
            }
        }
    }
}

/// A named control: the name above, the control below, and what is wrong with it.
struct Labeled<Content: View>: View {
    let name: String
    let hint: String?
    let problem: String?
    let content: Content

    init(_ name: String, hint: String? = nil, problem: String? = nil, @ViewBuilder content: () -> Content) {
        self.name = name
        self.hint = hint
        self.problem = problem
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name)
                .font(.xsMedium)
                .foregroundStyle(Color.faded)
            content
            if let p = problem, !p.isEmpty {
                Label(p, systemImage: Tone.DANGER.symbol)
                    .font(.xs)
                    .foregroundStyle(Tone.DANGER.color)
            } else if let h = hint, !h.isEmpty {
                Text(h)
                    .font(.xs)
                    .foregroundStyle(Color.faded)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The progress of a calculation, with a way to stop it.
struct JobBar: View {
    let title: String
    let fraction: Double?
    let cancelling: Bool
    let cancel: (() -> Void)?

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(title)
                    .font(.sm)
                Spacer()
                if let stop = cancel {
                    Button(cancelling ? "Stopping…" : "Stop", action: stop)
                        .disabled(cancelling)
                }
            }
            if let f = fraction {
                ProgressView(value: Swift.min(1, Swift.max(0, f)))
            } else {
                ProgressView()
                    .progressViewStyle(.linear)
            }
        }
    }
}

/// A page of cards that scrolls, with the same margins on every device.
struct Page<Content: View>: View {
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                content
            }
            .frame(maxWidth: 1100, alignment: .leading)
            .frame(maxWidth: .infinity)
            .padding(16)
        }
        .background(Color.page)
    }
}
