# Contributing

Thanks for your interest in the NoMercy native player libraries. The [README](./README.md) explains the layout and the daily commands.

## Reporting issues

- Bug? File a [GitHub issue](https://github.com/NoMercy-Entertainment/nomercy-player-kmp/issues) with a minimal reproduction. Include the package, its version, the target (Android, iOS, tvOS, JVM, wasm), and a stack trace if you have one.
- Security? Do not file a public issue. See [SECURITY.md](./SECURITY.md).
- Question? The full docs live at [docs.nomercy.tv/player/](https://docs.nomercy.tv/player/).

## Local development

```bash
git clone https://github.com/NoMercy-Entertainment/nomercy-player-kmp.git
cd nomercy-player-kmp
./gradlew projects                          # the ten Gradle projects
./gradlew -p packages/core build            # one package: tests, detekt, API check
./gradlew :core:jvmTest :video-player:jvmTest :music-player:jvmTest
./gradlew apiCheck detekt
```

JDK 21 is required (`JAVA_HOME`). Apple targets build on macOS only.

## Pull requests

- Branch off `master`. Feature branches: `feat/<short-description>`. Fixes: `fix/<short-description>`.
- Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat`, `fix`, `chore`, `docs`, `refactor`, `test`, `perf`, `ci`). Imperative, lowercase subject, no trailing period.
- New features need tests. Bug fixes need a regression test.
- A change to a public declaration needs the API dump regenerated (`./gradlew apiDump`) and committed.
- Run `./gradlew detekt` before you push. CI rejects detekt failures.
- No `Co-Authored-By` trailers unless you paired live.
- The commit-msg hook lives in `.githooks/`; point Git at it with `git config core.hooksPath .githooks`.

## Plugin contributions

A plugin starts from `packages/core/templates/plugin`. The libraries ship only universal plugins. A domain-specific plugin belongs in its own package; open a discussion first.

## Releases

See [RELEASING.md](./RELEASING.md).
