import Foundation
@testable import WarehouseCubeKit

/** A window that is not there: it writes down what it was asked and hands over the file it was given. */
final class FakeHost: WarehouseCubeKit.Host {
    private let loop: Loop
    var file: FileRef? = nil
    var dark: Bool = false
    var printFailure: Error? = nil
    let accepts = JList<String>()
    let downloads = JList<String>()
    let printed = JList<String>()
    let themes = JList<Bool>()

    init(_ loop: Loop) {
        self.loop = loop
    }

    func pickFile(_ accept: String) -> Promise<FileRef?> {
        accepts.add(accept)
        return Promise<FileRef?>.resolved(loop, file)
    }

    func download(_ url: String) {
        downloads.add(url)
    }

    func print(_ html: String) throws {
        if let failure = printFailure {
            throw failure
        }
        printed.add(html)
    }

    func prefersDark() -> Bool {
        return dark
    }

    func applyTheme(_ d: Bool) {
        themes.add(d)
    }
}
