import UIKit
import UniformTypeIdentifiers
import WebKit
import WarehouseCubeKit

/// Files, printing and the theme on iPhone and iPad. Projects and reports are kept in the app's own
/// folder, which the Files app shows; a finished report is also offered for sharing.
final class DeviceFiles: NSObject, Desktop, WarehouseCubeKit.Host {
    var loop: Loop?
    var problem: ((String, String) -> Void)?

    private let lock = NSLock()
    private var written: URL?
    private var picking: DocumentPicking?
    private var printing: PagePrinting?

    // ---- where files are kept

    private func folder(_ name: String) throws -> URL {
        let documents = try FileManager.default.url(for: .documentDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
        let f = documents.appendingPathComponent(name, isDirectory: true)
        try FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }

    /// A name that is still free: "Load.warehousecube", "Load 2.warehousecube", ...
    private func free(_ folder: URL, _ filename: String) -> URL {
        let first = folder.appendingPathComponent(filename)
        let ending = first.pathExtension
        let stem = first.deletingPathExtension().lastPathComponent
        var at = first
        var n = 2
        while FileManager.default.fileExists(atPath: at.path) {
            at = folder.appendingPathComponent(ending.isEmpty ? "\(stem) \(n)" : "\(stem) \(n).\(ending)")
            n += 1
        }
        return at
    }

    private static func isProject(_ name: String) -> Bool {
        return name.lowercased().hasSuffix(".warehousecube")
    }

    // ---- Desktop: asked from the backend's thread, never from the main thread

    func saveDialog(_ filename: String, _ types: JList<String>) -> String? {
        let project = DeviceFiles.isProject(filename)
        guard let to = try? folder(project ? "Projects" : "Reports") else {
            return nil
        }
        let url = free(to, filename)
        lock.lock()
        written = project ? nil : url
        lock.unlock()
        return url.path
    }

    func openDialog(_ types: JList<String>) -> String? {
        let done = DispatchSemaphore(value: 0)
        var chosen: URL?
        DispatchQueue.main.async {
            self.pick([DeviceFiles.projectType]) { url in
                chosen = url
                done.signal()
            }
        }
        done.wait()
        guard let from = chosen, let to = try? folder("Projects") else {
            return nil
        }
        let kept = free(to, from.lastPathComponent)
        do {
            try FileManager.default.copyItem(at: from, to: kept)
            return kept.path
        } catch {
            return from.path
        }
    }

    /// After a call of the backend: a report that was written is offered for sharing.
    func afterCall(_ method: String) {
        lock.lock()
        let url = written
        written = nil
        lock.unlock()
        guard let made = url, FileManager.default.fileExists(atPath: made.path) else {
            return
        }
        DispatchQueue.main.async {
            guard let top = DeviceFiles.top() else {
                return
            }
            let sheet = UIActivityViewController(activityItems: [made], applicationActivities: nil)
            sheet.popoverPresentationController?.sourceView = top.view
            sheet.popoverPresentationController?.sourceRect = CGRect(x: top.view.bounds.midX, y: top.view.bounds.midY, width: 1, height: 1)
            sheet.popoverPresentationController?.permittedArrowDirections = []
            top.present(sheet, animated: true)
        }
    }

    /// A file handed to the app: a project is kept in the app's folder, anything else is read at once.
    func incoming(_ url: URL) throws -> FileRef {
        let to = try folder("Projects")
        if DeviceFiles.isProject(url.lastPathComponent) {
            if url.deletingLastPathComponent().standardizedFileURL.path == to.standardizedFileURL.path {
                return FileRef.of(url.path)
            }
            let kept = free(to, url.lastPathComponent)
            try FileManager.default.copyItem(at: url, to: kept)
            return FileRef.of(kept.path)
        }
        return FileRef.of(url.lastPathComponent, [UInt8](try Data(contentsOf: url)))
    }

    // ---- Host

    func pickFile(_ accept: String) -> Promise<FileRef?> {
        let promise = Promise<FileRef?>(loop ?? MainLoop())
        pick(DeviceFiles.types(accept)) { url in
            promise.resolve(url.map { FileRef.of($0.path) })
        }
        return promise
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
        // of the device, not of the window: that one has the theme chosen before
        return UIScreen.main.traitCollection.userInterfaceStyle == .dark
    }

    func applyTheme(_ dark: Bool) {
        // SwiftUI follows the state (see RootView)
    }

    // ---- choosing a file

    static let projectType: UTType = UTType(filenameExtension: "warehousecube") ?? .data

    static func types(_ accept: String) -> [UTType] {
        var out: [UTType] = []
        for part in accept.split(separator: ",") {
            let p = part.trimmingCharacters(in: .whitespaces)
            if p.hasPrefix("."), let t = UTType(filenameExtension: String(p.dropFirst())) {
                out.append(t)
            } else if let t = UTType(mimeType: p) {
                out.append(t)
            }
        }
        return out.isEmpty ? [.item] : out
    }

    private func pick(_ types: [UTType], _ done: @escaping (URL?) -> Void) {
        guard let top = DeviceFiles.top() else {
            done(nil)
            return
        }
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: types, asCopy: true)
        let picking = DocumentPicking { [weak self] url in
            self?.picking = nil
            done(url)
        }
        self.picking = picking
        picker.delegate = picking
        top.present(picker, animated: true)
    }

    /// The controller in front, to present something on.
    static func top() -> UIViewController? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let scene = scenes.first { $0.activationState == .foregroundActive } ?? scenes.first
        var at = (scene?.windows.first { $0.isKeyWindow } ?? scene?.windows.first)?.rootViewController
        while let next = at?.presentedViewController, !next.isBeingDismissed {
            at = next
        }
        return at
    }
}

private final class DocumentPicking: NSObject, UIDocumentPickerDelegate {
    private var done: ((URL?) -> Void)?

    init(_ done: @escaping (URL?) -> Void) {
        self.done = done
    }

    private func finish(_ url: URL?) {
        let f = done
        done = nil
        f?(url)
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        finish(urls.first)
    }

    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
        finish(nil)
    }
}

/// Prints a page the backend wrote, through a web view that lays it out.
private final class PagePrinting: NSObject, WKNavigationDelegate {
    private let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 794, height: 1123))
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
        let printer = UIPrintInteractionController.shared
        let info = UIPrintInfo(dictionary: nil)
        info.outputType = .general
        info.jobName = "WarehouseCube"
        printer.printInfo = info
        printer.printFormatter = web.viewPrintFormatter()
        let finished: UIPrintInteractionController.CompletionHandler = { [weak self] _, _, _ in
            self?.done()
        }
        if UIDevice.current.userInterfaceIdiom == .pad, let view = DeviceFiles.top()?.view {
            printer.present(from: CGRect(x: view.bounds.midX, y: view.bounds.midY, width: 1, height: 1), in: view, animated: true, completionHandler: finished)
        } else {
            printer.present(animated: true, completionHandler: finished)
        }
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        done()
    }
}
