# Testing

Run only the package you changed, then the root gates once.

| Gate | Command |
|---|---|
| List projects | `./gradlew projects` |
| Core tests | `./gradlew :core:jvmTest` |
| Video and music tests | `./gradlew :video-player:jvmTest :music-player:jvmTest` |
| Public API | `./gradlew apiCheck` (JVM and klib dumps in each package's `api/`) |
| Style | `./gradlew detekt` (config in `config/detekt/`) |
| Contract drift | `./gradlew -p packages/<package> parityConformance` |
| Wasm tests | `./gradlew :core:wasmJsBrowserTest` (Chrome through karma, config in `karma.config.d/`) |
| Release scripts | `bash tools/test-release-maven.sh` |
| Apple | `./gradlew :core:iosSimulatorArm64Test` and the Swift suites (`packages/core/check.sh`); macOS only |

## Conformance

Each package vendors the web contract (`contract/`, `contract.lock`). `tools/sync-conformance.sh <package>` re-vendors it from `packages/core`; the conformance kit in `packages/core/conformance-kit` is the single source of the shared tests. The player scenarios live in `packages/core/scenarios` only, locked by `player.lock.json`.

## Device tests

Android device tests (`androidDeviceTest`) run on real hardware through the app repository, never in CI here.

## Rules

- A bug fix starts with a test that fails for the bug.
- Tests use made-up data: documentation IP ranges and placeholder ids.
- `CoreVersionPinTest` proves the generated core version equals the library version; with one `VERSION_NAME` it can only fail when the generated constant is stale.
