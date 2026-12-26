// swift-tools-version:5.9
import Foundation
import PackageDescription

// One manifest for the whole repository: SwiftPM reads one root Package.swift and resolves
// semver tags. By default the engines are the release zips; NOMERCY_SPM_LOCAL=1 uses a local build.
let local = ProcessInfo.processInfo.environment["NOMERCY_SPM_LOCAL"] == "1"
let releases = "https://github.com/NoMercy-Entertainment/nomercy-player-kmp/releases/download/v0.3.4"

let coreEngine: Target = local
    ? .binaryTarget(
        name: "NoMercyPlayerCore",
        path: "packages/core/build/XCFrameworks/release/NoMercyPlayerCore.xcframework"
    )
    : .binaryTarget(
        name: "NoMercyPlayerCore",
        url: "\(releases)/NoMercyPlayerCore.xcframework.zip",
        checksum: "1460b056289f5e186fd9badd917e3539e95bacfb9c5ce70c1bc639c5357174cd"
    )

let videoEngine: Target = local
    ? .binaryTarget(
        name: "NoMercyVideoPlayer",
        path: "packages/video-player/build/XCFrameworks/release/NoMercyVideoPlayer.xcframework"
    )
    : .binaryTarget(
        name: "NoMercyVideoPlayer",
        url: "\(releases)/NoMercyVideoPlayer.xcframework.zip",
        checksum: "73d3f435591c6eb1c3d552e2a77492a70cb06b00c20d5586338489038215bf49"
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
