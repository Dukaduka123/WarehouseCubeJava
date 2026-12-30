// swift-tools-version:5.9
import PackageDescription

let package = Package(
    name: "Measure",
    platforms: [
        .iOS(.v15),
        .macOS(.v12)
    ],
    products: [
        .library(name: "Measure", targets: ["Measure"])
    ],
    targets: [
        .target(name: "Measure", path: "Sources/Measure"),
        .testTarget(name: "MeasureTests", dependencies: ["Measure"], path: "Tests/MeasureTests")
    ]
)
