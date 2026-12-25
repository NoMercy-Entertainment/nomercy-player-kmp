# NoMercy Player KMP

Native players for video and music on Kotlin Multiplatform, built on one shared engine. They give you playback, a queue, subtitles, a typed event bus and a plugin system on Android, iOS, tvOS, the JVM desktop and wasm. This is the native sibling of [`nomercy-player-web`](https://github.com/NoMercy-Entertainment/nomercy-player-web); the web package is the specification for the API.

This repository holds three packages that release together at one version. Maven group `tv.nomercy`.

| Package | What it is | Maven artifacts |
| --- | --- | --- |
| [`core`](packages/core) | The engine: queue, transport, plugin runtime, event bus, ports for platform engines. | `nomercy-player-core-kmp`, `-testing`, `-compose` |
| [`video-player`](packages/video-player) | The video player: HLS, styled subtitles through libass, chapters, cast, TV control. | `nomercy-video-player-kmp`, `-compose`, `-ass-subtitles` |
| [`music-player`](packages/music-player) | The music player: queue, crossfade, lyrics. | `nomercy-music-player-kmp`, `-compose` |

Video and music depend on core. The Compose modules are separate artifacts so a consumer with its own chrome can decline them.

## Using a package

Releases attach to the GitHub release and to `repo.nomercy.tv/maven`.

```kotlin
dependencies {
    implementation("tv.nomercy:nomercy-video-player-kmp:0.3.0")
    // Styled ASS subtitles, only when you need them.
    implementation("tv.nomercy:nomercy-video-player-ass-subtitles:0.3.0")
}
```

Swift Package Manager consumers add this repository; the root `Package.swift` exposes `NoMercyPlayerCore`, `NoMercyPlayerDevTools`, `NoMercyVideoPlayer` and `NoMercyPlayer`.

## Working in the repository

```bash
./gradlew projects
./gradlew :core:jvmTest :video-player:jvmTest :music-player:jvmTest
./gradlew apiCheck detekt
```

JDK 21 is required. Apple targets build on macOS only. See [CONTRIBUTING.md](./CONTRIBUTING.md), [TESTING.md](./TESTING.md) and [RELEASING.md](./RELEASING.md). Package-level docs are in each package's `README.md`.

## License

Apache-2.0. See [LICENSE](./LICENSE).
