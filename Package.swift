// swift-tools-version:5.9
import Foundation
import PackageDescription

// One manifest for the whole repository: SwiftPM reads one root Package.swift and resolves
// semver tags. By default the engines are the release zips; NOMERCY_SPM_LOCAL=1 uses a local build.
let local = ProcessInfo.processInfo.environment["NOMERCY_SPM_LOCAL"] == "1"
let releases = "https://github.com/NoMercy-Entertainment/nomercy-player-kmp/releases/download/v0.2.36"

let coreEngine: Target = local
    ? .binaryTarget(
        name: "NoMercyPlayerCore",
        path: "packages/core/build/XCFrameworks/release/NoMercyPlayerCore.xcframework"
    )
    : .binaryTarget(
        name: "NoMercyPlayerCore",
        url: "\(releases)/NoMercyPlayerCore.xcframework.zip",
        checksum: "9559690bb1deb29ba77f202138910a7a88f11a22b9d5335641b6eafeed60a3da"
    )

let videoEngine: Target = local
    ? .binaryTarget(
        name: "NoMercyVideoPlayer",
        path: "packages/video-player/build/XCFrameworks/release/NoMercyVideoPlayer.xcframework"
    )
    : .binaryTarget(
        name: "NoMercyVideoPlayer",
        url: "\(releases)/NoMercyVideoPlayer.xcframework.zip",
        checksum: "1ac66b99bb14d098345c3400a6a10c1ee3c214188ba5645b06b6f751d86ede1f"
    )

let package = Package(
    name: "NoMercyPlayer",
    platforms: [.iOS(.v15), .tvOS(.v15)],
    products: [
        .library(name: "NoMercyPlayerCore", targets: ["NoMercyPlayerCore"]),
        .library(name: "NoMercyPlayerDevTools", targets: ["NoMercyPlayerDevTools"]),
        .library(name: "NoMercyVideoPlayer", targets: ["NoMercyVideoPlayer"]),
        .library(name: "NoMercyPlayer", targets: ["NoMercyPlayer"]),
    ],
    targets: [
        coreEngine,
        videoEngine,
        .target(
            name: "NoMercyPlayerDevTools",
            dependencies: ["NoMercyPlayerCore"],
            path: "packages/core/Sources/NoMercyPlayerDevTools"
        ),
        .testTarget(
            name: "NoMercyPlayerDevToolsTests",
            dependencies: ["NoMercyPlayerDevTools"],
            path: "packages/core/Tests/NoMercyPlayerDevToolsTests"
        ),
        .target(
            name: "NoMercyPlayer",
            dependencies: ["NoMercyVideoPlayer"],
            path: "packages/video-player/apple/NoMercyPlayer/Sources/NoMercyPlayer"
        ),
    ]
)
