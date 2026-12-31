import Foundation

/**
 * What the state needs from the window it lives in: choosing a file, handing over a download,
 * printing, and the theme. The application's window implements it; tests give a stand-in.
 */
// PORT: Foundation has a `Host` of its own on the Mac and on Linux. A file outside this module that
// imports both writes `WarehouseCubeKit.Host`.
public protocol Host: AnyObject {

    /**
     * Let the user choose one file. `accept` lists what may be chosen, as file endings and
     * content types separated by commas (".xlsx,.xls,.csv"). Settles with null when the user
     * chose nothing.
     */
    func pickFile(_ accept: String) -> Promise<FileRef?>

    /** Hand over a file the backend offers for download at this address. Only used when the backend has no file dialogs of its own. */
    func download(_ url: String)

    /** Print a page the backend wrote. Throws when printing cannot start. */
    func print(_ html: String) throws

    /** Does the system ask for dark windows? */
    func prefersDark() -> Bool

    /** The theme on screen changed: `dark` says which one it is now. */
    func applyTheme(_ dark: Bool)
}
