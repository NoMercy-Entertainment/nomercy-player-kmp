// swift-tools-version:5.9
import Foundation
import PackageDescription

// One manifest for the whole repository: SwiftPM reads one root Package.swift and resolves
// semver tags. By default the engines are the release zips; NOMERCY_SPM_LOCAL=1 uses a local build.
let local = ProcessInfo.processInfo.environment["NOMERCY_SPM_LOCAL"] == "1"
let releases = "https://github.com/NoMercy-Entertainment/nomercy-player-kmp/releases/download/v0.3.1"

let coreEngine: Target = local
    ? .binaryTarget(
        name: "NoMercyPlayerCore",
        path: "packages/core/build/XCFrameworks/release/NoMercyPlayerCore.xcframework"
    )
    : .binaryTarget(
        name: "NoMercyPlayerCore",
        url: "\(releases)/NoMercyPlayerCore.xcframework.zip",
        checksum: "36c0180bf9e3c790adeb5488a12f32757e7d7d2cfa1cf2fb823c71557dcbb3bd"
    )

let videoEngine: Target = local
    ? .binaryTarget(
        name: "NoMercyVideoPlayer",
        path: "packages/video-player/build/XCFrameworks/release/NoMercyVideoPlayer.xcframework"
    )
    : .binaryTarget(
        name: "NoMercyVideoPlayer",
        url: "\(releases)/NoMercyVideoPlayer.xcframework.zip",
        checksum: "eb278f04d19b15bab55cb4b7d001afb670bdbb0a70ea7678c1e552969d00e76d"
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
