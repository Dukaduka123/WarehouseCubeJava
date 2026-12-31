import SwiftUI
import WarehouseCubeKit

/// WarehouseCube for iPhone, iPad and Mac.
@main
struct WarehouseCubeApp: App {
    @StateObject private var app = AppModel()

    init() {
        Theme.start()
    }

    var body: some Scene {
        #if os(macOS)
        // one window: the program holds one project
        Window("WarehouseCube", id: "main") {
            RootView()
                .environmentObject(app)
                .frame(minWidth: 980, minHeight: 640)
        }
        .commands { commands }
        #else
        WindowGroup {
            RootView()
                .environmentObject(app)
        }
        .commands { commands }
        #endif
    }

    @CommandsBuilder private var commands: some Commands {
        CommandGroup(replacing: .newItem) {
            Button("New Load") { app.store.newProjectAction() }
                .keyboardShortcut("n")
            Button("Open…") { app.store.openProject(nil) }
                .keyboardShortcut("o")
        }
        CommandGroup(replacing: .saveItem) {
            Button("Save") { app.store.saveProject() }
                .keyboardShortcut("s")
            Button("Save As…") { app.store.saveProject(true) }
                .keyboardShortcut("s", modifiers: [.command, .shift])
        }
    }
}
