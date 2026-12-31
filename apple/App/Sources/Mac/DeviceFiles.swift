import AppKit
import UniformTypeIdentifiers
import WebKit
import WarehouseCubeKit

/// Files, printing and the theme on the Mac: the system's own dialogs.
final class DeviceFiles: NSObject, Desktop, WarehouseCubeKit.Host {
    var loop: Loop?
    var problem: ((String, String) -> Void)?
    private var printing: PagePrinting?

    /// "PDF document (*.pdf)" says the ending pdf; "All files (*.*)" says nothing.
    private static func types(_ offered: JList<String>) -> [UTType] {
        var out: [UTType] = []
        for text in offered {
            guard let from = text.range(of: "(*."), let to = text.range(of: ")", options: .backwards), from.upperBound < to.lowerBound else {
                continue
            }
            let ending = String(text[from.upperBound..<to.lowerBound])
            if ending != "*", let t = UTType(filenameExtension: ending) {
                out.append(t)
            }
        }
        return out
    }

    /// Asked from the backend's thread: the dialog is shown on the main thread and this one waits.
    private func onMain<T>(_ work: @escaping () -> T) -> T {
        if Thread.isMainThread {
            return work()
        }
        return DispatchQueue.main.sync(execute: work)
    }

    func saveDialog(_ filename: String, _ types: JList<String>) -> String? {
        return onMain {
            let panel = NSSavePanel()
            panel.nameFieldStringValue = filename
            panel.allowedContentTypes = DeviceFiles.types(types)
            panel.canCreateDirectories = true
            return panel.runModal() == .OK ? panel.url?.path : nil
        }
    }

    func openDialog(_ types: JList<String>) -> String? {
        return onMain {
            return self.open(DeviceFiles.types(types))?.path
        }
    }

    private func open(_ types: [UTType]) -> URL? {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = types
        panel.allowsMultipleSelection = false
        panel.canChooseDirectories = false
        return panel.runModal() == .OK ? panel.url : nil
    }

    func afterCall(_ method: String) {
        // the user has chosen where the file goes
    }

    func incoming(_ url: URL) throws -> FileRef {
        return FileRef.of(url.path)
    }

    func pickFile(_ accept: String) -> Promise<FileRef?> {
        var types: [UTType] = []
        for part in accept.split(separator: ",") {
            let p = part.trimmingCharacters(in: .whitespaces)
            if p.hasPrefix("."), let t = UTType(filenameExtension: String(p.dropFirst())) {
                types.append(t)
            } else if let t = UTType(mimeType: p) {
                types.append(t)
            }
        }
        return Promise<FileRef?>.resolved(loop ?? MainLoop(), open(types).map { FileRef.of($0.path) })
    }

    func download(_ url: String) {
        // the backend has dialogs of its own here, so nothing is ever handed over as a download
    }

    func print(_ html: String) throws {
        let job = PagePrinting { [weak self] in
            self?.printing = nil
        }
        printing = job
        job.start(html)
    }

    func prefersDark() -> Bool {
        return NSApplication.shared.effectiveAppearance.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
    }

    func applyTheme(_ dark: Bool) {
        // SwiftUI follows the state (see RootView)
    }
}

/// Prints a page the backend wrote, through a web view that lays it out.
private final class PagePrinting: NSObject, WKNavigationDelegate {
    private let web = WKWebView(frame: NSRect(x: 0, y: 0, width: 794, height: 1123))
    private let done: () -> Void

    init(_ done: @escaping () -> Void) {
        self.done = done
        super.init()
        web.navigationDelegate = self
    }

    func start(_ html: String) {
        web.loadHTMLString(html, baseURL: nil)
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        let operation = web.printOperation(with: NSPrintInfo.shared)
        operation.view?.frame = web.bounds
        operation.showsPrintPanel = true
        operation.showsProgressPanel = true
        if let window = NSApplication.shared.keyWindow ?? NSApplication.shared.windows.first {
            operation.runModal(for: window, delegate: self, didRun: #selector(ran), contextInfo: nil)
        } else {
            done()
        }
    }

    @objc private func ran(_ operation: NSPrintOperation, success: Bool, contextInfo: UnsafeMutableRawPointer?) {
        done()
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        done()
    }
}
