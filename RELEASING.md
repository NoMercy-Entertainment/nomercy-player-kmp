# Releasing

Core, video and music release together at one version. This is where the KMP repository differs from the web one, which versions each package on its own.

## How a release works

1. Bump `VERSION_NAME` in the root `gradle.properties`. One number covers all eight artifacts.
2. Push to `master`. A push never publishes.
3. Push a tag `vX.Y.Z` (plain semver with a `v`; Swift Package Manager and the Maven index both read this form).
4. `.github/workflows/publish.yml` fails when the tag differs from `VERSION_NAME`, runs `./gradlew build`, signs and attaches every Maven file to the GitHub release (`tools/release-maven.sh`), tells `nomercy-packages` to list the version, and attaches the two XCFrameworks.

Maven Central is off by default. Set the repository variable `MAVEN_CENTRAL=on` to also publish there; Central caps the free tier per month, so batch releases.

To withdraw a release, run `.github/workflows/retract.yml`. Maven artifacts are append-only; ship a fixed version and bump every consumer.

## What a release ships

Group `tv.nomercy`, ids unchanged from the three old repositories:

| Gradle project | Artifact id |
|---|---|
| `:core` | `nomercy-player-core-kmp` |
| `:core:testing` | `nomercy-player-core-kmp-testing` |
| `:core:ui-compose` | `nomercy-player-core-kmp-compose` |
| `:video-player` | `nomercy-video-player-kmp` |
| `:video-player:ui-compose` | `nomercy-video-player-compose` |
| `:video-player:subtitles-libass` | `nomercy-video-player-subtitles-libass` |
| `:music-player` | `nomercy-music-player-kmp` |
| `:music-player:ui-compose` | `nomercy-music-player-compose` |

The root `Package.swift` carries the core and video products. Tags before the fold keep their package prefix (`core-v0.2.34`, `video-v0.2.34`, `music-v0.2.33`) as imported history.
