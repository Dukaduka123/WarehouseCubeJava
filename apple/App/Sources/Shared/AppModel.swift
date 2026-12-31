import SwiftUI
import WarehouseCubeKit

/// The state of the program for SwiftUI. The rules live in `Store` (WarehouseCubeKit); this class
/// only hands every new state to the views. Everything here is used on the main thread.
final class AppModel: ObservableObject {
    @Published private(set) var state: AppState
    @Published private(set) var toasts: [Toasts.Toast] = []

    let store: Store
    let files: DeviceFiles
    private let loop: MainLoop
    private let backend: DeviceBackend

    init() {
        let files = DeviceFiles()
        let api = Api(true, nil)
        api.setWindow(files)
        let backend = DeviceBackend(api, files)
        let loop = MainLoop()
        let store = Store(backend, loop, files)
        files.loop = loop
        self.files = files
        self.backend = backend
        self.loop = loop
        self.store = store
        self.state = store.get()
        files.problem = { [weak store] title, words in
            _ = store?.toasts().error(title, words)
        }
        _ = store.subscribe { [weak self] now, _ in
            self?.state = now
        }
        store.toasts().onToast { [weak self] t in
            self?.show(t)
        }
        store.toasts().onDismiss { [weak self] id in
            self?.toasts.removeAll { $0.id == id }
        }
        ViewerCapture.register(store)
        let started: Promise<Void> = store.start()
        #if DEBUG
        Look.begin(store, started)
        #else
        _ = started
        #endif
    }

    private func show(_ t: Toasts.Toast) {
        toasts.append(t)
        if toasts.count > 3 {
            toasts.removeFirst(toasts.count - 3)
        }
        let id = t.id
        DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(t.durationMs)) { [weak self] in
            self?.toasts.removeAll { $0.id == id }
        }
    }

    func dismiss(_ toast: Toasts.Toast) {
        toasts.removeAll { $0.id == toast.id }
    }

    /// Units chosen by the user ("in", "lb", ...).
    var lengthUnit: String { calm("in") { try Store.lengthUnit(self.state) } }
    var weightUnit: String { calm("lb") { try Store.weightUnit(self.state) } }

    /// Ask with the one confirmation dialog; `then` runs only when the user agreed.
    func ask(_ title: String, _ words: String?, _ confirm: String?, _ destructive: Bool, _ then: @escaping () -> Void) {
        _ = store.ask(title, words, confirm, destructive).thenRun { yes in
            if yes {
                then()
            }
        }
    }

    /// A project file given to the app from outside (Files, Finder, a drop on the window).
    func take(_ url: URL) {
        let open = url.startAccessingSecurityScopedResource()
        defer {
            if open {
                url.stopAccessingSecurityScopedResource()
            }
        }
        do {
            store.takeFile(try files.incoming(url))
        } catch {
            _ = store.toasts().error("The file could not be read", error.localizedDescription)
        }
    }
}

/// Work out something to show. The functions of the logic can fail on data that is not what it
/// should be; a view then shows the stand-in instead.
func calm<T>(_ otherwise: T, _ work: () throws -> T) -> T {
    do {
        return try work()
    } catch {
        return otherwise
    }
}

/// Like `calm`, for what may be missing.
func calmly<T>(_ work: () throws -> T?) -> T? {
    do {
        return try work()
    } catch {
        return nil
    }
}

/// The backend of the app, which offers a finished report to the user where files have no
/// save dialog (iPhone and iPad).
final class DeviceBackend: Backend {
    private let api: Api
    private let files: DeviceFiles

    init(_ api: Api, _ files: DeviceFiles) {
        self.api = api
        self.files = files
    }

    func call(_ method: String?, _ paramsJson: String?) -> String {
        let answer = api.call(method, paramsJson)
        files.afterCall(method ?? "")
        return answer
    }
}
