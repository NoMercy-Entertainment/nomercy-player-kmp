// swift-tools-version:5.9
import Foundation
import PackageDescription

// One manifest for the whole repository: SwiftPM reads one root Package.swift and resolves
// semver tags. By default the engines are the release zips; NOMERCY_SPM_LOCAL=1 uses a local build.
let local = ProcessInfo.processInfo.environment["NOMERCY_SPM_LOCAL"] == "1"
let releases = "https://github.com/NoMercy-Entertainment/nomercy-player-kmp/releases/download/v0.2.41"

let coreEngine: Target = local
    ? .binaryTarget(
        name: "NoMercyPlayerCore",
        path: "packages/core/build/XCFrameworks/release/NoMercyPlayerCore.xcframework"
    )
    : .binaryTarget(
        name: "NoMercyPlayerCore",
        url: "\(releases)/NoMercyPlayerCore.xcframework.zip",
        checksum: "66e87a656945ebef2c1f85afa3b4d90981b9b50e9231dd076519d8387d06eb61"
    )

let videoEngine: Target = local
    ? .binaryTarget(
        name: "NoMercyVideoPlayer",
        path: "packages/video-player/build/XCFrameworks/release/NoMercyVideoPlayer.xcframework"
    )
    : .binaryTarget(
        name: "NoMercyVideoPlayer",
        url: "\(releases)/NoMercyVideoPlayer.xcframework.zip",
        checksum: "c276f10c79683ec90460b94f25b9d421dafa2926c017e453e6bfa01c8f783129"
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
