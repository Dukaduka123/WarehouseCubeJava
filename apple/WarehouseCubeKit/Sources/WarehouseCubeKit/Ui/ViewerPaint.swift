import Foundation

/**
 * Colours given by the caller instead of the colouring the user picked: pallets by their
 * status, for example. With a paint the view hides its "Colour by" choice and shows a fixed
 * legend with `title` above `legend`.
 *
 * - `title`: the heading of the legend
 * - `colorOf`: the colour of a placed unit, as `#rrggbb`
 * - `glass`: which units are drawn see-through (a forecast, not something that stands
 *   there); nil when none are
 * - `legend`: the entries of the legend, in order
 */
public final class ViewerPaint {
    public let title: String
    public let colorOf: (PyDict) throws -> String?
    public let glass: ((PyDict) throws -> Bool)?
    public let legend: JList<Entry>

    /** One line of the legend: words and a colour; `glass` shows the swatch at half strength. */
    public final class Entry {
        public let label: String
        public let color: String
        public let glass: Bool

        public init(_ label: String, _ color: String, _ glass: Bool) {
            self.label = label
            self.color = color
            self.glass = glass
        }

        public convenience init(_ label: String, _ color: String) {
            self.init(label, color, false)
        }
    }

    public init(_ title: String, _ colorOf: @escaping (PyDict) throws -> String?, _ glass: ((PyDict) throws -> Bool)?, _ legend: JList<Entry>) {
        self.title = title
        self.colorOf = colorOf
        self.glass = glass
        self.legend = legend
    }

    public convenience init(_ title: String, _ colorOf: @escaping (PyDict) throws -> String?, _ legend: JList<Entry>) {
        self.init(title, colorOf, nil, legend)
    }
}
