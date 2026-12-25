# nomercy-video-player-kmp

The video half of the NoMercy player trio, for Kotlin Multiplatform.

Everything a player does — transport, queue, volume, time, state, plugins,
lifecycle — lives in [`nomercy-player-core-kmp`][core]. This library adds only
what makes a player a *video* player: the video-domain surface (fullscreen,
picture-in-picture, theater, aspect ratio, the video rect, segment skipping),
the video backends, and the nineteen events in `VideoEvents` that only a video
player has.

No core method is restated here. A listener for `play` uses `CoreEvents.Play`
even on a video player: there is one bus and one set of names, and the split is
about which library owns the declaration.

## Building it

Run this in the root of the repository:

```
./gradlew :video-player:build
```

Core is a project in this repository, so a change to it is picked up without
publishing first. The subtitle engine comes from `repo.nomercy.tv/maven`. A
`nomercy-libass` checkout next to this repository replaces it in a local build.

## What is here

The library is three pieces, and a consumer takes only what it needs.

`nomercy-video-player-kmp` is the player itself: the video event registry and
its payload types, `NMVideoPlayer`, the backend bridge, and the subtitle
parsers. It has no UI and no native subtitle library.

`:ui-compose` is the drop-in view for Android and the desktop — a media surface
with one play/pause control bound to the player's state. Compose is a
dependency you should be able to decline, which is why it is a separate module.
Apple gets SwiftUI instead: `apple/NoMercyPlayer` is an SPM package with the
same view for iOS and tvOS. A Compose surface on iOS would fight the app it was
embedded in.

A host that draws its own controls shows the player's notices with
`PlayerMessageOverlay(player, strings)`. To place some notices elsewhere, read the
message with `rememberChromeMessage` and pass it to `PlayerMessageOverlay(message, modifier)`.

`:ass-subtitles` is the plugin that draws styled ASS subtitles. Its artifact is
`tv.nomercy:nomercy-video-player-ass-subtitles`; up to 0.2 it was
`nomercy-video-player-subtitles-libass`, with the class `SubtitlePlugin`. It listens
to the player and hands the chosen file and its fonts to `tv.nomercy:engine-kmp`, from the
[nomercy-libass][libass] repository. That engine carries its own libass for
every platform: JNA on Android and the desktop, Kotlin/Native cinterop on Apple.

```kotlin
val subtitles = AssSubtitlesPlugin.create(context) ?: error(AssSubtitlesPlugin.whyUnavailable().orEmpty())
player.addPlugin(subtitles)
```

`context` is the same `PlatformContext` the player takes. `create` loads libass, so
call it off the main thread.

The defaults need no setup. An app that wants other limits passes
`options = LibassEngineOptions(...)`; the engine's
[contract][settings] lists them. The text size is `subtitles.renderer().fontScale(1.25)`:
dialogue follows it, signs keep the size they were drawn at.

On Android, `AssVideoEffect` draws the subtitles into the decoded video and
`PlayerFrameSource` (in `:ui-compose`) times `AssSubtitleLayer` from the decoder.
An app that uses `AssVideoEffect(context)` adds `androidx.media3:media3-effect` to
its own build. Below about 2.5 GB of memory the effect stays off, because the extra
video frames make such a device stutter; the app then shows `AssSubtitleLayer`
(`videoEffectActive` on the backend says which one draws).

Where a platform has no libass it says so rather than failing at the point of
use — ask `AssSubtitlesPlugin.whyUnavailable()` and you get a sentence, not a stack
trace.

## What is proven, and where

Nothing below says "it compiles". Each row is a behaviour, the command that
measures it, and where that command can run.

| Behaviour | Android | Desktop | iOS | tvOS |
|---|---|---|---|---|
| The control toggles playback | `testAndroidHostTest` | `jvmTest` | `xcodebuild test` | `xcodebuild test` |
| The engine's own state redraws the control | `testAndroidHostTest` | `jvmTest` | `xcodebuild test` | `xcodebuild test` |
| The select key toggles playback with nothing to aim at | `testAndroidHostTest` | `jvmTest` | n/a | `xcodebuild test` |
| Video paints | `connectedAndroidDeviceTest` | `jvmTest` | device QA | device QA |
| The control draws over the video | — | `jvmTest` | device QA | device QA |
| One ASS cue rasterizes visible pixels | `connectedAndroidDeviceTest` | `jvmTest` | `iosSimulatorArm64Test` | `iosSimulatorArm64Test` |
| Fonts are attached before the track loads | `jvmTest` | `jvmTest` | `jvmTest` | `jvmTest` |

CI runs everything except the device rows. Those need hardware attached, and
they run from a developer machine — the matrix does not pretend to cover them.
Video painting on Android is proven on a phone and on an Android TV box.

## What libass needs from the machine

Nothing. libass, FreeType, FriBidi, HarfBuzz and a fallback font are inside the
engine package for Android, iOS, tvOS, macOS, Linux and Windows. A libass that the
machine has installed is not used.

## What the subtitle gate proves, and where

The claim being made is not that libass initialises. It is that a real anime
track renders correctly: the Rail Wars! opening, with the Negotiate Free face it
attaches, fetched through the same authenticated path a player uses. The same
assertions run on every surface from one shared source file, so a binding that
drifts is a red test rather than a difference nobody looks for.

| surface | binding | where it runs | in CI |
| --- | --- | --- | --- |
| Android phone | JNA | hardware | no |
| Android TV | JNA | hardware | no |
| iOS | cinterop, `ios-arm64` slice | simulator | yes |
| tvOS | cinterop, `tvos-arm64` slice | simulator | yes |
| Linux desktop | JNA | runner | yes |
| macOS desktop | JNA | runner | yes |
| Windows desktop | JNA | runner | yes |

Android ships libass for `arm64-v8a`, `armeabi-v7a` and `x86_64`. A 32-bit `x86`
device or emulator image gets no ASS renderer: `create` returns null and
`whyUnavailable()` gives the reason. Test on an `x86_64` image.

**Android is not in CI and is not pretending to be.** The runners have no
device, and an emulator running a subtitle renderer under software rendering
measures the emulator. It runs on a Galaxy A13, a Nokia Streaming Box 8010 and
an 8000 before anything ships, and the memory tiers exist because of what the
8000 does to a 128MB libass cache.

**A desktop that cannot load libass fails in CI.** The jobs set
`NOMERCY_REQUIRE_LIBASS=1`, so the gate stops with the reason libass gave. Without
that variable the gate prints the reason and skips.

### Missing fonts

A font that cannot be downloaded or read is reported (`libass:font/missing`,
`libass:font/unreadable`, `libass:font/manifest-invalid`) and its lines are drawn in the
bundled fallback font. The subtitles stay on screen.

[core]: ../core
[libass]: https://github.com/NoMercy-Entertainment/nomercy-libass
[settings]: https://github.com/NoMercy-Entertainment/nomercy-libass/blob/master/contract/ENGINE.md#settings
