import Foundation

/**
 * Colours of freight in the 3D view.
 *
 * Hues come from one categorical palette, used in a fixed order (it was checked for both
 * themes and for colour blindness). Yellow is left out on purpose: it marks the item that is
 * being loaded now. A load can have thousands of SKUs and nobody can tell thousands of colours
 * apart, so the classes with the most loaded volume get a hue and the rest share "Other".
 * Ordered quantities (weight, loading sequence) use one hue from light to dark, in a few named
 * bands. Colour is never the only cue: the legend names every class and every unit can be
 * inspected.
 *
 * A theme is `"light"` or `"dark"`; what to colour by is one of
 * `sku, category, destination, weight, sequence, type`. A colour is its text, "#rrggbb".
 */
public enum Colors {

    /** One colour in both themes. */
    public final class Swatch {
        public let light: String
        public let dark: String

        public init(_ light: String, _ dark: String) {
            self.light = light
            self.dark = dark
        }

        public func of(_ theme: String?) -> String {
            return theme == "dark" ? dark : light
        }
    }

    private static let BLUE = Swatch("#257de0", "#338ced")
    private static let ORANGE = Swatch("#f47230", "#e76624")
    private static let AQUA = Swatch("#00b894", "#00a888")
    private static let VIOLET = Swatch("#6a4ce2", "#9887ef")
    private static let MAGENTA = Swatch("#ee7fac", "#e24d8b")
    private static let GREEN = Swatch("#008a17", "#0aac23")
    private static let RED = Swatch("#ec4647", "#eb6263")

    public static let NEUTRAL = Swatch("#8792a2", "#7d8798")
    /** The item to load now (and nothing else) is yellow. */
    public static let HIGHLIGHT: String = "#ffd400"

    public static let TYPE_COLORS: JMap<String, Swatch> = {
        let colors = JMap<String, Swatch>()
        colors.put("carton", NEUTRAL)
        colors.put("pallet", BLUE)
        colors.put("crate", ORANGE)
        colors.put("long", AQUA)
        colors.put("appliance", VIOLET)
        colors.put("irregular", MAGENTA)
        colors.put("furniture", GREEN)
        return colors
    }()
    public static let TYPE_ORDER: JList<String> =
        JList<String>.of("carton", "pallet", "crate", "long", "appliance", "irregular", "furniture")
    public static let TYPE_LABELS: JMap<String, String> = {
        let labels = JMap<String, String>()
        labels.put("carton", "Carton")
        labels.put("pallet", "Pallet")
        labels.put("crate", "Crate")
        labels.put("long", "Long item")
        labels.put("appliance", "Appliance")
        labels.put("furniture", "Furniture")
        labels.put("irregular", "Irregular (bounding box)")
        return labels
    }()

    /** One hue, light to dark: for things that have an order. */
    private static let RAMP_LIGHT: JList<String> = JList<String>.of("#a9cdf6", "#84b9f3", "#519ced", "#257de0", "#1b64be", "#0f4a96")
    private static let RAMP_DARK: JList<String> = JList<String>.of("#cce3fd", "#9dc8f7", "#6aabf1", "#338ced", "#2370cd", "#1757ac")
    private static let SLOTS: JList<Swatch> = JList<Swatch>.of(BLUE, ORANGE, AQUA, VIOLET, MAGENTA, GREEN, RED)
    public static let MAX_CLASS_COLORS: Int = SLOTS.size()

    public static let COLOR_BY: JList<Units.Option> = JList<Units.Option>.of(
            Units.Option("sku", "SKU"),
            Units.Option("category", "Category"),
            Units.Option("destination", "Destination"),
            Units.Option("weight", "Weight"),
            Units.Option("sequence", "Loading sequence"),
            Units.Option("type", "Freight type"))

    /** One line of the legend: a class, its colour and how many placed units it has. */
    public final class LegendEntry: Hashable {
        public let key: String
        public let label: String
        public let color: String
        public let count: Int

        public init(_ key: String, _ label: String, _ color: String, _ count: Int) {
            self.key = key
            self.label = label
            self.color = color
            self.count = count
        }

        public static func == (_ a: LegendEntry, _ b: LegendEntry) -> Bool {
            return a.key == b.key && a.label == b.label && a.color == b.color && a.count == b.count
        }

        public func hash(into hasher: inout Hasher) {
            hasher.combine(key)
            hasher.combine(label)
            hasher.combine(color)
            hasher.combine(count)
        }
    }

    /** The colours of one plan. */
    // PORT: in Java the field and the method of one thing have one name; the methods keep theirs.
    public final class ColorScheme {
        private let colorFor: (PyDict) -> String
        private let keyFor: (PyDict) -> String
        private let entries: JList<LegendEntry>
        private let remark: String?

        init(_ colorOf: @escaping (PyDict) -> String, _ keyOf: @escaping (PyDict) -> String, _ legend: JList<LegendEntry>, _ note: String?) {
            colorFor = colorOf
            keyFor = keyOf
            entries = legend
            remark = note
        }

        /** The colour of a placed unit. */
        public func colorOf(_ placement: PyDict) -> String {
            return colorFor(placement)
        }

        /** Legend key of a placed unit (what the legend toggles hide). */
        public func keyOf(_ placement: PyDict) -> String {
            return keyFor(placement)
        }

        public func legend() -> JList<LegendEntry> {
            return entries
        }

        /** Said under the legend when it needs a word of explanation; null when it does not. */
        public func note() -> String? {
            return remark
        }
    }

    private static func text(_ doc: PyDict?, _ key: String) -> String {
        return Docs.str(doc, key) ?? ""
    }

    /** The index of the placement's line, or -1 when it has none in the list. */
    private static func lineIndex(_ p: PyDict, _ size: Int) -> Int {
        guard let i = Docs.num(p, "line"), i >= 0, i < Double(size), Js.isInteger(i) else {
            return -1
        }
        return jInt(i)
    }

    private static func lineOf(_ lines: JList<PyDict>, _ p: PyDict) -> PyDict? {
        let i: Int = lineIndex(p, lines.size())
        return i < 0 ? nil : lines.get(i)
    }

    private static func unknownColor(_ theme: String?) -> String {
        return theme == "light" ? "#c3c9d2" : "#4b5462"
    }

    /** Classes by name: the biggest (by loaded volume) get a hue, the rest are "Other". */
    private static func byClass(_ lines: JList<PyDict>, _ placements: JList<PyDict>, _ theme: String?, _ prefix: String,
                                _ classOf: (PyDict) -> String, _ emptyLabel: String, _ noun: String) -> ColorScheme {
        let units = JMap<String, Int>()
        let volume = JMap<String, Double>()
        let lineClass = JList<String>()
        for l in lines {
            lineClass.add(Js.trim(classOf(l)))
        }
        let classOfPlacement: (PyDict) -> String = { p in
            let i: Int = lineIndex(p, lineClass.size())
            return i < 0 ? "" : lineClass.get(i)
        }
        for p in placements {
            let c: String = classOfPlacement(p)
            let l: Double = Docs.num(p, "l", Double.nan)
            let w: Double = Docs.num(p, "w", Double.nan)
            let h: Double = Docs.num(p, "h", Double.nan)
            units.merge(c, 1) { a, b in a + b }
            volume.merge(c, l * w * h) { a, b in a + b }
        }
        let ranked = JList<String>()
        for c in units.keySet() {
            if !c.isEmpty {
                ranked.add(c)
            }
        }
        ranked.sort { a, b in
            let d: Double = volume.getOrDefault(b, 0) - volume.getOrDefault(a, 0)
            if d != 0 && !d.isNaN {
                return d < 0 ? -1 : 1
            }
            return RootCollator.compare(a, b)
        }
        let named: JList<String> = ranked.subList(0, Swift.min(MAX_CLASS_COLORS, ranked.size()))
        let slot = JMap<String, String>()
        for i in 0..<named.size() {
            slot.put(named.get(i), SLOTS.get(i).of(theme))
        }
        let neutral: String = NEUTRAL.of(theme)
        let legend = JList<LegendEntry>()
        for c in named {
            legend.add(LegendEntry(prefix + ":" + c, c, slot.getOrDefault(c, neutral), units.getOrDefault(c, 0)))
        }
        let rest: JList<String> = ranked.subList(named.size(), ranked.size())
        if !rest.isEmpty() {
            var n: Int = 0
            for c in rest {
                n += units.getOrDefault(c, 0)
            }
            legend.add(LegendEntry(prefix + ":~other", "Other (" + String(rest.size()) + " " + noun + ")", neutral, n))
        }
        let none: String = unknownColor(theme)
        if let n = units.get("") {
            legend.add(LegendEntry(prefix + ":~none", emptyLabel, none, n))
        }
        let note: String? = rest.isEmpty() ? nil
                : "The " + String(MAX_CLASS_COLORS) + " with the most loaded volume have their own colour."
        return ColorScheme({ p in
            let c: String = classOfPlacement(p)
            return c.isEmpty ? none : slot.getOrDefault(c, neutral)
        }, { p in
            let c: String = classOfPlacement(p)
            if c.isEmpty {
                return prefix + ":~none"
            }
            return slot.containsKey(c) ? prefix + ":" + c : prefix + ":~other"
        }, legend, note)
    }

    /** Up to `max` bands of equal width over [lo, hi]; fewer when the values allow. */
    public static func bands(_ lo: Double, _ hi: Double, _ max: Int) -> JList<JList<Double>> {
        let out = JList<JList<Double>>()
        if !(hi > lo) {
            out.add(JList<Double>.of(lo, hi))
            return out
        }
        let n: Double = Double(max)
        for i in 0..<Swift.max(0, max) {
            let from: Double = lo + ((hi - lo) * Double(i)) / n
            let to: Double = lo + ((hi - lo) * Double(i + 1)) / n
            out.add(JList<Double>.of(from, to))
        }
        return out
    }

    private static func bandIndex(_ v: Double, _ lo: Double, _ hi: Double, _ n: Int) -> Int {
        if !(hi > lo) {
            return 0
        }
        let at: Double = (((v - lo) / (hi - lo)) * Double(n)).rounded(.down)
        return jInt(jMin(Double(n - 1), jMax(0, at)))
    }

    // PORT: null in Java when there is no such band (a unit with a step below 1); here it is the
    // neutral colour, so that every unit has one.
    /** The shade of band `i` of `n`; the neutral colour when there is no such band. */
    private static func shade(_ ramp: JList<String>, _ i: Int, _ n: Int, _ theme: String?) -> String {
        let at: Int = n == 1 ? 3 : jInt(Js.round((Double(i) / Double(n - 1)) * Double(ramp.size() - 1)))
        return at < 0 || at >= ramp.size() ? NEUTRAL.of(theme) : ramp.get(at)
    }

    public static func colorScheme(_ lines: JList<PyDict>, _ placements: JList<PyDict>, _ by: String?, _ theme: String?) throws -> ColorScheme {
        return try colorScheme(lines, placements, by, theme, nil)
    }

    /**
     * Colours for one plan. The assignment depends only on the plan (its lines and placements),
     * never on what is currently visible, so hiding a class or stepping through the load never
     * repaints the rest.
     *
     * weightText: formats a weight in the user's unit (for the weight legend); null: whole kilograms
     */
    public static func colorScheme(_ lines: JList<PyDict>, _ placements: JList<PyDict>, _ by: String?, _ theme: String?,
                                   _ weightText: ((Double) throws -> String)?) throws -> ColorScheme {
        if by == "sku" {
            return byClass(lines, placements, theme, "sku", { l in
                text(l, "sku").isEmpty ? text(l, "name") : text(l, "sku")
            }, "No SKU", "SKUs")
        }
        if by == "category" {
            return byClass(lines, placements, theme, "cat", { l in text(l, "category") }, "No category", "categories")
        }
        if by == "destination" {
            return byClass(lines, placements, theme, "dest", { l in
                if !text(l, "destination").isEmpty {
                    return text(l, "destination")
                }
                return l.get("delivery_stop") != nil ? "Stop " + stop(l.get("delivery_stop")) : ""
            }, "No destination", "destinations")
        }
        let ramp: JList<String> = theme == "dark" ? RAMP_DARK : RAMP_LIGHT
        if by == "weight" {
            return try byWeight(lines, placements, theme, ramp, weightText)
        }
        if by == "sequence" {
            return bySequence(placements, theme, ramp)
        }

        let counts = JMap<String, Int>()
        for p in placements {
            counts.merge(typeOf(lines, p), 1) { a, b in a + b }
        }
        let legend = JList<LegendEntry>()
        for t in TYPE_ORDER {
            let count: Int = counts.getOrDefault(t, 0)
            if count > 0 {
                legend.add(LegendEntry("type:" + t, TYPE_LABELS.getOrDefault(t, t), TYPE_COLORS.getOrDefault(t, NEUTRAL).of(theme), count))
            }
        }
        return ColorScheme({ p in TYPE_COLORS.getOrDefault(typeOf(lines, p), NEUTRAL).of(theme) },
                           { p in "type:" + typeOf(lines, p) },
                           legend,
                           nil)
    }

    private static func byWeight(_ lines: JList<PyDict>, _ placements: JList<PyDict>, _ theme: String?, _ ramp: JList<String>,
                                 _ weightText: ((Double) throws -> String)?) throws -> ColorScheme {
        let used = JSet<Int>()
        for p in placements {
            used.add(lineIndex(p, lines.size()))
        }
        let known = JList<Double>()
        for i in 0..<lines.size() {
            if let w = Docs.num(lines.get(i), "weight_kg"), used.contains(i) {
                known.add(w)
            }
        }
        let unknownColor: String = Colors.unknownColor(theme)
        let usual: (Double) throws -> String = { kg in Js.str(Js.round(kg)) + " kg" }
        let text: (Double) throws -> String = weightText ?? usual
        if known.isEmpty() {
            let legend = JList<LegendEntry>()
            if !placements.isEmpty() {
                legend.add(LegendEntry("w:unknown", "Weight unknown", unknownColor, placements.size()))
            }
            return ColorScheme({ _ in unknownColor }, { _ in "w:unknown" }, legend, nil)
        }
        var least: Double = known.get(0)
        var most: Double = known.get(0)
        for w in known {
            least = jCompare(w, least) < 0 ? w : least
            most = jCompare(w, most) > 0 ? w : most
        }
        let lo: Double = least
        let hi: Double = most
        let list: JList<JList<Double>> = bands(lo, hi, Swift.min(ramp.size(), JSet<Double>(known).size()))
        let n: Int = list.size()
        let counts = JList<Int>(repeating: 0, count: n)
        var unknown: Int = 0
        for p in placements {
            if let w = Docs.num(lineOf(lines, p), "weight_kg") {
                counts[bandIndex(w, lo, hi, n)] += 1
            } else {
                unknown += 1
            }
        }
        let legend = JList<LegendEntry>()
        for i in 0..<n {
            let a: Double = list.get(i)[0]
            let b: Double = list.get(i)[1]
            if counts[i] > 0 {
                var label: String = try text(a)
                if n != 1 && a != b {
                    label += " – "
                    label += try text(b)
                }
                legend.add(LegendEntry("w:" + String(i), label, shade(ramp, i, n, theme), counts[i]))
            }
        }
        if unknown > 0 {
            legend.add(LegendEntry("w:unknown", "Weight unknown", unknownColor, unknown))
        }
        return ColorScheme({ p in
            guard let w = Docs.num(lineOf(lines, p), "weight_kg") else {
                return unknownColor
            }
            return shade(ramp, bandIndex(w, lo, hi, n), n, theme)
        }, { p in
            guard let w = Docs.num(lineOf(lines, p), "weight_kg") else {
                return "w:unknown"
            }
            return "w:" + String(bandIndex(w, lo, hi, n))
        }, legend, "Weight of one unit. Darker is heavier.")
    }

    private static func bySequence(_ placements: JList<PyDict>, _ theme: String?, _ ramp: JList<String>) -> ColorScheme {
        let total: Int = placements.size()
        let n: Int = Swift.min(ramp.size(), Swift.max(1, total))
        let size: Int = Swift.max(1, jInt((Double(total) / Double(n)).rounded(.up)))
        let idx: (PyDict) -> Int = { p in
            let at: Double = ((Docs.num(p, "step", Double.nan) - 1) / Double(size)).rounded(.down)
            return jInt(jMin(Double(n - 1), at))
        }
        let legend = JList<LegendEntry>()
        for i in 0..<n {
            let first: Int = i * size + 1
            let last: Int = Swift.min(total, (i + 1) * size)
            if first > total {
                break
            }
            let label: String = first == last ? "Step " + String(first) : "Steps " + String(first) + "–" + String(last)
            legend.add(LegendEntry("seq:" + String(i), label, shade(ramp, i, n, theme), last - first + 1))
        }
        return ColorScheme({ p in shade(ramp, idx(p), n, theme) }, { p in "seq:" + String(idx(p)) }, legend,
                           "Lighter loads first, darker loads last.")
    }

    private static func stop(_ v: Any?) -> String {
        if let d = Docs.num(v) {
            return Js.str(d)
        }
        return jStr(v)
    }

    private static func typeOf(_ lines: JList<PyDict>, _ p: PyDict) -> String {
        return Docs.str(lineOf(lines, p), "freight_type") ?? "carton"
    }

    // PORT: helper. Java's `Collator.getInstance(Locale.ROOT)`: signs, then digits, then letters
    // without regard to accents and case; spaces, dashes and accents decide next, then lower case
    // before upper case. The signs and letters of Latin-1 stand where Java has them; every other
    // character comes after them, by its number (as in Java, except some rarer signs).
    private enum RootCollator {
        /** What one character is compared by: all zero is a character that does not count. */
        private struct Element: Equatable {
            let primary: Int
            let secondary: Int
            let tertiary: Int

            init(_ primary: Int, _ secondary: Int, _ tertiary: Int) {
                self.primary = primary
                self.secondary = secondary
                self.tertiary = tertiary
            }
        }

        private static let SIGNS: String = "_¯,;:!¡?¿/.´`^¨~·¸'\"«»()[]{}§¶©®@¤¢$€£¥*\\&#%+±÷×<=>¬|¦°µ0123456789¼½¾"
        private static let LETTERS: String = "abcdðefghijklmnopqrstuvwxyz"

        private static let PLACES: JMap<Int, Int> = {
            let m = JMap<Int, Int>()
            for c in jCodePoints(SIGNS + LETTERS) {
                m.put(c, m.size() + 1)
            }
            return m
        }()

        private static let ACCENTS: JList<Int> = JList<Int>.of(0x301, 0x300, 0x306, 0x302, 0x30c, 0x30a, 0x30d, 0x308, 0x30b, 0x303,
                0x307, 0x304, 0x327, 0x328, 0x323)

        private static func letter(_ c: Int, _ tertiary: Int) -> Element {
            return Element(PLACES.getOrDefault(c, 0), 0, tertiary)
        }

        private static func elements(_ text: String) -> [Element] {
            var out: [Element] = []
            for c in jCodePoints(text.decomposedStringWithCanonicalMapping) {
                if c >= 0x41 && c <= 0x5a {                              // 'A' to 'Z'
                    out.append(letter(c + 32, 1))
                } else if let place = PLACES.get(c) {
                    out.append(Element(place, 0, 0))
                } else if (c >= 9 && c <= 13) || c == 0x20 || c == 0xa0 {
                    out.append(Element(0, c == 0xa0 ? 2 : 1, 0))
                } else if c < 0x20 || (c >= 0x7f && c <= 0x9f) {
                    continue                                             // does not count at all
                } else if c >= 0x300 && c < 0x370 {
                    let at: Int = ACCENTS.indexOf(c)
                    out.append(Element(0, at >= 0 ? 0x10 + at : c - 0x300 + 0x24, 0))
                } else if c == 0x2d || c == 0xad || (c >= 0x2010 && c <= 0x2015) {
                    out.append(Element(0, 0x200 + (c >= 0x2010 ? c - 0x2010 + 2 : c == 0x2d ? 0 : 1), 0))
                } else if c == 0xe6 || c == 0xc6 {                       // 'æ', 'Æ'
                    out.append(letter(97, c == 0xe6 ? 2 : 3))
                    out.append(letter(101, 1))
                } else if c == 0xdf {                                    // 'ß'
                    out.append(letter(115, 2))
                    out.append(letter(115, 1))
                } else if c == 0xfe || c == 0xde {                       // 'þ', 'Þ'
                    out.append(letter(116, c == 0xfe ? 2 : 3))
                    out.append(letter(104, 1))
                } else if c == 0xd0 {                                    // 'Ð'
                    out.append(letter(0xf0, 1))
                } else {
                    out.append(Element(0x10000 + c, 0, 0))
                }
            }
            return out
        }

        static func compare(_ a: String, _ b: String) -> Int {
            let x: [Element] = elements(a)
            let y: [Element] = elements(b)
            var i: Int = 0
            var j: Int = 0
            var result: Int = 0
            var bySecondary: Bool = true
            var byTertiary: Bool = true
            while i < x.count && j < y.count {
                let s: Element = x[i]
                let t: Element = y[j]
                if s.primary == t.primary {
                    if bySecondary && s != t {
                        if s.secondary != t.secondary {
                            result = s.secondary < t.secondary ? -1 : 1
                            bySecondary = false
                        } else if byTertiary {
                            result = s.tertiary < t.tertiary ? -1 : 1
                            byTertiary = false
                        }
                    }
                    i += 1
                    j += 1
                } else if s.primary == 0 {
                    if bySecondary {
                        result = 1
                        bySecondary = false
                    }
                    i += 1
                } else if t.primary == 0 {
                    if bySecondary {
                        result = -1
                        bySecondary = false
                    }
                    j += 1
                } else {
                    return s.primary < t.primary ? -1 : 1
                }
            }
            while i < x.count {
                if x[i].primary != 0 {
                    return 1
                }
                if bySecondary {
                    result = 1
                    bySecondary = false
                }
                i += 1
            }
            while j < y.count {
                if y[j].primary != 0 {
                    return -1
                }
                if bySecondary {
                    result = -1
                    bySecondary = false
                }
                j += 1
            }
            return result
        }
    }
}
