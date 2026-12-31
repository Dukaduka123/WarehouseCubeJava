import Foundation
import WarehouseCubeKit

/// Loads that come with the app for trying it out: made up at random, with a planned truck, packed
/// pallets and an approved loading plan. Opened as a new load, so that saving never touches them.
enum TestLoads {
    private static var last: URL?

    private static var files: [URL] {
        (Bundle.main.urls(forResourcesWithExtension: "warehousecube", subdirectory: nil) ?? [])
            .filter { $0.lastPathComponent.hasPrefix("test-load-") }
            .sorted { $0.lastPathComponent < $1.lastPathComponent }
    }

    /// Opens one of them, another one than the last time.
    @discardableResult
    static func open(_ store: Store) -> Promise<Void> {
        let all = files
        let others = all.filter { $0 != last }
        guard let file = (others.isEmpty ? all : others).randomElement(), let data = try? Data(contentsOf: file) else {
            store.toasts().error("The test load could not be read.", "Install the app again.")
            return Promise<Void>.resolved(store.loop(), ())
        }
        last = file
        return store.openProjectFile(FileRef(file.lastPathComponent, nil, [UInt8](data)))
    }
}
