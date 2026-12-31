import Foundation

// PORT: the Java texts say "click"; on an iPhone and an iPad a finger taps. Everywhere else the words
// are those of the Java program, which the tests compare.
/** The word for choosing something on this device. */
public enum Touch {
    #if os(iOS)
    public static let CLICK: String = "Tap"
    public static let CLICK_SMALL: String = "tap"
    #else
    public static let CLICK: String = "Click"
    public static let CLICK_SMALL: String = "click"
    #endif
}
