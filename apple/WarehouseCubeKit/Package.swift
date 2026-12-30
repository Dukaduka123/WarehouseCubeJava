// swift-tools-version:5.9
import PackageDescription

// WarehouseCube for iPhone, iPad and Mac: everything of the program that is not a screen.
// A faithful port of the Java packages util, engine, core, io and app (src/main/java), file by
// file, tested against the same reference results (src/test/resources/golden).
let package = Package(
    name: "WarehouseCubeKit",
    platforms: [
        .iOS(.v16),
        .macOS(.v13)
    ],
    products: [
        .library(name: "WarehouseCubeKit", targets: ["WarehouseCubeKit"])
    ],
    targets: [
        .target(name: "WarehouseCubeKit", path: "Sources/WarehouseCubeKit"),
        .testTarget(name: "WarehouseCubeKitTests", dependencies: ["WarehouseCubeKit"], path: "Tests/WarehouseCubeKitTests")
    ]
)
