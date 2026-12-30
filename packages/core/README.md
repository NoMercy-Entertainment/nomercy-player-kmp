# nomercy-player-core-kmp

The shared engine behind the NoMercy native players. It holds the parts that have
nothing to do with a screen or a decoder: the event system, playback state, the
plugin runtime, and the ports that platform engines plug into.

This is the Kotlin Multiplatform sibling of
[`@nomercy-entertainment/nomercy-player-core`](https://www.npmjs.com/package/@nomercy-entertainment/nomercy-player-core).
The web package is the specification. Where the two disagree, the web package is
right and this one has a bug.

## Status

Scaffold. The build, the publishing pipeline, and the gates are in place and
proven; the engine itself is being written on top of them. Nothing is published
to Maven Central yet.

## Playback errors

Use `player.errorText(event)` inside an `Error`, `Warning` or `ItemFailed` listener on either player.
It also accepts a thrown `PlayerError`. Show the returned sentence and keep the code for support.
The player uses the selected language or the device language. Compose can pass its locale as
the second argument. App translations take priority over the built-in sentences.

Run `node tools/generate-error-text.mjs WEB_ROOT --check` from the repository root to compare
the native tables with the web player checkout. Omit `--check` to regenerate both files.

## After a connection failure

ExoPlayer needs a new prepare or load after a fatal playback error.
On Android the default network monitor reports when the connection returns.
The player reopens a title interrupted during playback at its last reported position.
Pausing or leaving the title cancels that recovery.
Apple and desktop use a static monitor by default. If the engine cannot resume
on its own, supply a network monitor or call `play()` to retry.

## Cast: the item follows now-playing

While a cast session plays this player's own media, the `cast-sender` plugin
updates the cast item in place when `media-session` emits
`plugin:media-session:metadata` (title, artist, album, cover). No reload, so no
gap; same behaviour as web's `queueUpdateItems`. Override `nowPlayingMetadata()`
to change the mapping. Errors go to `cast:error`.

Platform caveat: the update runs through `CastSession.updateNowPlaying`. Only a
session backed by the Android Cast framework implements it; every other
platform keeps the default no-op.

## Screen rate: the film waits for the switch

A screen is black for about a second while it changes its refresh rate. The
video backend holds picture and sound for that time, and the player reads as
waiting. `matchFrameRate = false` turns the switching off, and then nothing
waits. `screenChangeLimitMs` is the longest wait (2000 by default).

| Platform | |
|---|---|
| Android TV and phone | holds when the system switches with a black screen |
| Web | no such API: a page cannot change the screen's rate |

## Decoder warnings

Android can play a damaged place without telling.
The player warns when Media3 reports a skipped sample. A decoder can also
replace sound with silence or hide a picture error without reporting it.

## Targets

| Target | Consumed by |
|---|---|
| `androidTarget` | the Android phone and TV app |
| `jvm` | the desktop client and the test harness |
| `iosArm64`, `iosSimulatorArm64`, `iosX64` | the iOS app, through `NoMercyPlayerCore.xcframework` |
| `tvosArm64`, `tvosSimulatorArm64` | the tvOS app, through the same xcframework |

## Building

You need JDK 21 and an Android SDK. Everything except linking Apple frameworks
builds on any host, including Windows and Linux, because Kotlin/Native compiles
klibs without Apple hardware.

```
./gradlew build
```

That runs the JVM and Android tests, detekt, and both API checks. Running the
Apple unit tests and linking the xcframework needs macOS:

```
./gradlew iosSimulatorArm64Test tvosSimulatorArm64Test
./gradlew assembleNoMercyPlayerCoreXCFramework
```

## Gates

Four things fail the build, and none of them have a baseline file to hide in.

**Public API.** Every public symbol is recorded in `api/`. Adding, removing or
changing one without updating those files fails `apiCheck`. Both the JVM surface
and the Kotlin/Native klib surface are covered, so an Apple-only change is caught
on a Linux runner. Run `./gradlew apiDump` when a change to the surface is
intended, and read the diff before committing it.

**Complexity.** `config/detekt/detekt.yml` sets thresholds below detekt's own
defaults. This is a library that people read to learn the plugin API, so every
function in it is documentation whether it was meant to be or not.

**Versions.** `KIT_VERSION` and `CONTRACT_VERSION` are generated from
`gradle.properties` at build time and never typed into Kotlin. A hand-maintained
version constant and the test asserting it drift together silently, which is
exactly how the web contract generator once claimed to describe a release that
had already been superseded.

**Tag and version agreement.** Publishing checks that the git tag matches
`VERSION_NAME` before it uploads anything.

## Web methods with no native twin

| Web | What to use on native |
|---|---|
| `audioContext` | No Web Audio graph. Use the player's equalizer and audio-processor plugins. |
| `container` | No DOM element. Put the video surface composable from `ui-compose` in your own layout. |
| `videoElement` | No `<video>`. Use the video surface to draw, and `videoSize` and the player's own methods to read. |
| `selectAudioOutput` | No browser picker. Call `audioOutput(id)` with a device you list. |
| `experimental` | No run-time method table. Subclass the player and override the method. |

## Publishing

Through CI only, triggered by a `v*` tag, from the macOS runner. A multiplatform
publication has to carry every declared target, and the Apple frameworks can only
be linked on Apple hardware. Publishing from anywhere else would ship an artifact
that quietly has no Apple variants in it.

## Licence

Apache 2.0. See [LICENSE](LICENSE).
