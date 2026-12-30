import Foundation

/**
 * What the backend asks of the window it runs in: the system's dialogs for choosing where to
 * save a file and which file to open. Without a window (the self-test) there is no desktop and
 * files go to an output folder instead.
 *
 * The backend asks from the thread its method was called on, which waits for the answer: the
 * dialog itself belongs on the interface thread, so a method that may open one must not be
 * called from there.
 */
public protocol Desktop: AnyObject {
    /**
     * Ask where to save a file.
     *
     * filename: the name offered
     * types: the kinds of file offered, each as `"PDF document (*.pdf)"`
     *
     * Returns the path chosen, or nil when the user closed the dialog without choosing.
     */
    func saveDialog(_ filename: String, _ types: JList<String>) -> String?

    /**
     * Ask which file to open.
     *
     * types: the kinds of file offered, each as `"WarehouseCube project (*.warehousecube)"`
     *
     * Returns the path chosen, or nil when the user closed the dialog without choosing.
     */
    func openDialog(_ types: JList<String>) -> String?
}
