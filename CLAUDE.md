# nomercy-player-kmp

The NoMercy native player libraries for Kotlin Multiplatform: core (engine and plugin API), video-player and music-player, in one repository and one Gradle build. It is the KMP port of the web trio (`nomercy-player-web`). One player API, two references: web is the reference for the API and its quality bar; behavior follows what the native apps need, and a behavior change here is written up in web's API terms and ported to web in the same pass.

## Layout

- `packages/core`, `packages/video-player`, `packages/music-player`: one package each, with `src/`, `api/` (binary API dumps), `contract/`, `scenarios/` and the two lock files.
- Gradle projects are prefixed by package: `:core`, `:core:testing`, `:core:ui-compose`, `:core:detekt-player`, `:core:templates:plugin`, `:video-player`, `:video-player:ui-compose`, `:video-player:subtitles-libass`, `:music-player`, `:music-player:ui-compose`.
- `gradle/libs.versions.toml` (one catalog), `config/detekt/`, `karma.config.d/`, `tools/` (release and verify scripts, take a package argument where they need one), `.github/` (workflows and `scripts/affected.mjs`).
- Root `Package.swift` carries the Swift products (core and video).

## Hard rules

- Maven coordinates never change: group `tv.nomercy`, the eight artifact ids in [RELEASING.md](./RELEASING.md). They come from each package's `gradle.properties` (`POM_ARTIFACT_ID`), not from the Gradle path.
- One version for all packages (`VERSION_NAME` in the root `gradle.properties`) and plain `vX.Y.Z` tags.
- Library code stays basic and reusable: surfaces, frame data, lifecycle, generic helpers. Concrete plugin logic, shader hosts and bundled content are app code.
- A public declaration change regenerates the API dump (`./gradlew apiDump`) and commits it.
- Errors go through the core error system, never a raw console call or a swallowed catch.
- Commit messages: Conventional Commits, no attribution trailers.
- Apple targets cannot build on Windows; they are proven in CI on macOS.

## Commands

See [CONTRIBUTING.md](./CONTRIBUTING.md) and [TESTING.md](./TESTING.md). Heavy Gradle runs use `--no-daemon`.
