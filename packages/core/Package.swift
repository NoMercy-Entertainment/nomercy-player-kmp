// swift-tools-version:5.9
import PackageDescription

// Local manifest for check.sh, against `./gradlew :core:assembleNoMercyPlayerCoreXCFramework`.
// Consumers read the repository's root Package.swift, never this one.
let package = Package(
    name: "NoMercyPlayerCore",
    platforms: [.iOS(.v15), .tvOS(.v15)],
    products: [
        .library(name: "NoMercyPlayerCore", targets: ["NoMercyPlayerCore"]),
        .library(name: "NoMercyPlayerDevTools", targets: ["NoMercyPlayerDevTools"]),
    ],
    targets: [
        .binaryTarget(
            name: "NoMercyPlayerCore",
            path: "build/XCFrameworks/release/NoMercyPlayerCore.xcframework"
        ),
        .target(name: "NoMercyPlayerDevTools", dependencies: ["NoMercyPlayerCore"]),
        .testTarget(
            name: "NoMercyPlayerDevToolsTests",
            dependencies: ["NoMercyPlayerDevTools"]
        ),
    ]
)
