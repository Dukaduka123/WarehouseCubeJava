import SwiftUI
import WarehouseCubeKit

// The look of the desktop program: its colours, type, corners and controls, with the figures of
// its style sheet (src/main/resources/com/warehousecube/ui/theme.css). What is pressed with a
// finger is a little taller here than under a mouse.

// ---------------------------------------------------------------------- colours

#if os(iOS)
extension UIColor {
    static func duo(_ light: String, _ dark: String) -> UIColor {
        let bright = UIColor(Color(hex: light))
        let dim = UIColor(Color(hex: dark))
        return UIColor { $0.userInterfaceStyle == .dark ? dim : bright }
    }
}
#endif

extension Color {
    /// One colour, "#rrggbb", in the light theme and another in the dark one.
    static func duo(_ light: String, _ dark: String) -> Color {
        #if os(iOS)
        return Color(uiColor: UIColor.duo(light, dark))
        #else
        return Color.themed(Color(hex: light), dark: dark)
        #endif
    }

    /// The ground of the window, and of a panel on it.
    static let page = Color.duo("#f6f7f8", "#121315")
    static let card = Color.duo("#ffffff", "#18191c")
    static let popover = Color.duo("#ffffff", "#1e2024")
    /// Text, and text that steps back.
    static let ink = Color.duo("#16181c", "#e8e9ec")
    static let faded = Color.duo("#5a6069", "#9a9fa8")
    /// The blue of the program.
    static let brand = Color.duo("#1c64d0", "#2f7de6")
    /// A ground that is set off a little, and one that marks what is chosen in it.
    static let quiet = Color.duo("#f0f1f3", "#1e2023")
    static let lifted = Color.duo("#ffffff", "#2c2e32")
    /// Hairlines, and the lines around fields.
    static let line = Color.duo("#e1e3e7", "#26282d")
    static let fieldLine = Color.duo("#cdd1d7", "#33363c")
    static let field = Color.duo("#ffffff", "#202226")
}

// ---------------------------------------------------------------------- type

extension Font {
    /// Geist, the typeface of the program. It has two weights here: regular, and medium for everything stronger.
    static func geist(_ size: CGFloat, _ weight: Font.Weight = .regular) -> Font {
        let style: Font.TextStyle = size <= 12 ? .caption : size <= 14 ? .subheadline : size <= 16 ? .body : .title3
        return Font.custom(weight == .regular ? "Geist-Regular" : "Geist-Medium", size: size, relativeTo: style)
    }

    static let xxs = Font.geist(11)
    static let xxsMedium = Font.geist(11, .medium)
    static let xs = Font.geist(12)
    static let xsMedium = Font.geist(12, .medium)
    static let sm = Font.geist(14)
    static let smMedium = Font.geist(14, .medium)
    static let heading = Font.geist(15, .medium)
    static let md = Font.geist(16)
    static let mdMedium = Font.geist(16, .medium)
    static let lgMedium = Font.geist(18, .medium)
    static let xlMedium = Font.geist(20, .medium)
}

// ---------------------------------------------------------------------- surfaces

private struct FlatKey: EnvironmentKey {
    static let defaultValue: Bool = false
}

extension EnvironmentValues {
    /// Cards in a side panel are not boxes: a hairline divides them, as in the desktop program.
    var flatCards: Bool {
        get { self[FlatKey.self] }
        set { self[FlatKey.self] = newValue }
    }
}

extension View {
    /// A quiet panel: hairline border, square-ish corners, no shadow.
    func panel() -> some View {
        self
            .background(Color.card, in: RoundedRectangle(cornerRadius: 5))
            .overlay(RoundedRectangle(cornerRadius: 5).strokeBorder(Color.line).allowsHitTesting(false))
    }

    /// The ground of a side panel, whose cards are divided by hairlines.
    func sidePanel() -> some View {
        self
            .environment(\.flatCards, true)
            .background(Color.card)
    }

    /// The type and the colour of what can be pressed, for a whole window or dialog.
    func themed() -> some View {
        self
            .font(.sm)
            .tint(Color.brand)
    }

    /// A list or form on the ground of the page.
    func listGround() -> some View {
        self
            .scrollContentBackground(.hidden)
            .background(Color.page)
    }

    /// A picker as a menu, in the frame of a field. `shown`: the words of the choice made. The system
    /// draws them in its own type and size, so they are drawn here.
    @ViewBuilder func selectBox(_ name: String, _ shown: String) -> some View {
        #if os(iOS)
        Menu {
            self.pickerStyle(.inline).labelsHidden()
        } label: {
            HStack(spacing: 8) {
                Text(shown)
                    .font(.sm)
                    .lineLimit(1)
                Image(systemName: "chevron.down")
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundStyle(Color.faded)
            }
            .foregroundStyle(Color.ink)
            .padding(.horizontal, 10)
            .frame(minHeight: ThemeField.height)
            .background(Color.field, in: RoundedRectangle(cornerRadius: 6))
            .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Color.fieldLine))
            .contentShape(Rectangle())
        }
        .accessibilityLabel(name)
        .accessibilityValue(shown)
        #else
        self.pickerStyle(.menu).labelsHidden()
        #endif
    }
}

// ---------------------------------------------------------------------- controls

/// The buttons of the program: the blue one, the one with a hairline, and words that can be pressed.
struct ThemeButton: ButtonStyle {
    enum Kind {
        case main
        case outline
        case ghost
        case link
    }

    let kind: Kind

    func makeBody(configuration: Configuration) -> some View {
        ThemeButtonFace(kind: kind, configuration: configuration)
    }
}

private struct ThemeButtonFace: View {
    let kind: ThemeButton.Kind
    let configuration: ButtonStyleConfiguration
    @Environment(\.isEnabled) private var enabled: Bool
    @Environment(\.controlSize) private var size: ControlSize

    var body: some View {
        configuration.label
            .labelStyle(ThemeLabel())
            .font(size == .small || size == .mini ? .xsMedium : .smMedium)
            .foregroundStyle(ink)
            .padding(.horizontal, kind == .link ? 0 : 12)
            .frame(minHeight: height)
            .background(ground, in: RoundedRectangle(cornerRadius: 6))
            .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(kind == .outline ? Color.fieldLine : Color.clear))
            .contentShape(Rectangle())
            .opacity(enabled ? (configuration.isPressed ? 0.7 : 1) : 0.5)
    }

    private var dangerous: Bool {
        configuration.role == .destructive
    }

    private var ink: Color {
        switch kind {
        case .main: return Color.white
        case .outline, .ghost: return dangerous ? Tone.DANGER.color : Color.ink
        case .link: return dangerous ? Tone.DANGER.color : Color.brand
        }
    }

    private var ground: Color {
        switch kind {
        case .main: return dangerous ? Color.duo("#dc2626", "#e5484d") : Color.brand
        case .outline: return Color.field
        case .ghost, .link: return Color.clear
        }
    }

    private var height: CGFloat {
        #if os(iOS)
        switch size {
        case .mini, .small: return 30
        case .large: return 44
        default: return kind == .link ? 28 : 38
        }
        #else
        switch size {
        case .mini, .small: return 24
        case .large: return 36
        default: return kind == .link ? 20 : 30
        }
        #endif
    }
}

extension ButtonStyle where Self == ThemeButton {
    static var main: ThemeButton { ThemeButton(kind: .main) }
    static var outline: ThemeButton { ThemeButton(kind: .outline) }
    static var ghost: ThemeButton { ThemeButton(kind: .ghost) }
    // "link" is the name of a style of the system on the Mac
    static var words: ThemeButton { ThemeButton(kind: .link) }
}

/// Icon and words of a button, as close together in a list as anywhere else.
private struct ThemeLabel: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 8) {
            configuration.icon
            configuration.title
        }
    }
}

/// A text field in a hairline frame.
struct ThemeField: TextFieldStyle {
    // the one way there is to draw a text field
    func _body(configuration: TextField<Self._Label>) -> some View {
        configuration
            .textFieldStyle(.plain)
            .padding(.horizontal, 10)
            .frame(minHeight: ThemeField.height)
            .background(Color.field, in: RoundedRectangle(cornerRadius: 6))
            .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Color.fieldLine).allowsHitTesting(false))
    }

    #if os(iOS)
    static let height: CGFloat = 38
    #else
    static let height: CGFloat = 28
    #endif
}

/// What the system draws itself: the bars of dialogs, and the switch between parts.
enum Theme {
    static func start() {
        #if os(iOS)
        let ink = UIColor.duo("#16181c", "#e8e9ec")
        let faded = UIColor.duo("#5a6069", "#9a9fa8")
        let medium: UIFont = UIFont(name: "Geist-Medium", size: 13) ?? UIFont.systemFont(ofSize: 13, weight: .medium)
        let title: UIFont = UIFont(name: "Geist-Medium", size: 16) ?? UIFont.systemFont(ofSize: 16, weight: .medium)

        let parts = UISegmentedControl.appearance()
        // the system lays a grey veil of its own over the ground, so the ground is darker than it looks
        parts.backgroundColor = UIColor.duo("#f0f1f3", "#060607")
        parts.selectedSegmentTintColor = UIColor.duo("#ffffff", "#41444b")
        parts.setTitleTextAttributes([.font: medium, .foregroundColor: faded], for: .normal)
        parts.setTitleTextAttributes([.font: medium, .foregroundColor: ink], for: .selected)

        let bar = UINavigationBarAppearance()
        bar.configureWithOpaqueBackground()
        bar.backgroundColor = UIColor.duo("#ffffff", "#18191c")
        bar.shadowColor = UIColor.duo("#e1e3e7", "#26282d")
        bar.titleTextAttributes = [.font: title, .foregroundColor: ink]
        UINavigationBar.appearance().standardAppearance = bar
        UINavigationBar.appearance().compactAppearance = bar
        UINavigationBar.appearance().scrollEdgeAppearance = bar
        #endif
    }
}
