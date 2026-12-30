# Changelog

## [0.4.0] — 2026-12-30

### Breaking

- Test `player.fullscreen() == FullscreenState.ON`, `player.pip() == PipState.ON` and `player.theater() == TheaterState.ON`. The Boolean setters still work.
- `addSubtitleTrack()` returns the added `SubtitleTrack`. Use a block body for a wrapper that returns `Unit`.
- Add `opts: ActionOptions` to overrides of `addSubtitleTrack()` and `removeSubtitleTrack()`.
- Add `windowSeconds: Double?` to `prefetchAt()` overrides. Pass `nil` in Swift to keep the default window.
- Handle `ReceiverCommand.SetActiveTracks` and `ReceiverCommand.SetPlaybackRate` in every exhaustive `when` over `ReceiverCommand`.
- Return `NMVideoPlayer` from overrides of `setup()`, `addPlugin()`, `registerStream()` and `unregisterStream()`.
- In Swift, pass `seekStep: 10.0` when you create `AppleVideoSnapshot` or `TvTransportState` to keep the default skip distance.
- In Swift, pass `platform: UnconfiguredPlatform.shared` to `NMVideoPlayer` to keep the default platform.
- In Swift, pass `ActionOptions` when adding or removing subtitle tracks.
- In Swift, supply `positionMs`, `title`, `subtitles`, `subtitle`, `queue` and `queueIndex` for `ReceiverCommand.Launch`.
- In Swift, supply `tracks`, `activeTrackIds` and `playbackRate` for `ReceiverStateEvent`.
- In Swift, pass `wholeFileLimitBytes: 10_485_760` to `SubtitleOptions` for the default fallback limit.

### Added

- Pass `VideoSubsystems` to `setup()` to supply a `chapterSource`, `subtitleRenderer` or `subtitleStyleStore`.
- Read `live()` or listen for `live` to tell when a live stream is playing.
- `replaceSidecarTracks()` replaces subtitles, chapters, fonts and previews without reloading the video. Include every file you want to keep.
- Listen for `previews` to update the preview image from `previewSpriteUrl`.
- Set `SubtitleTrack.windows` to load styled subtitles in time windows.
- `SubtitleOptions.wholeFileLimitBytes` defaults to 10 MiB for fallback downloads when time windows fail.
- `GoogleCastReceiverTransport` and `AndroidGoogleCastTv` support playback on Android TV.
- `ReceiverCommand.Launch` carries the title, start position, subtitles, queue and queue index.
- `ReceiverStateEvent` reports `tracks`, `activeTrackIds` and `playbackRate`.
- Casting an item with only an `offer` sends the selected source URL.
- Use `observeFailures()` on the remote controller to handle cast errors.

### Changed

- Buttons, keys, double taps, TV previews and labels follow `seekStep` unless you set a control-specific distance.
- TV, Compose and SwiftUI controls go to the previous chapter in the first three seconds, then restart the current chapter.
- Replace `message()` and `clearMessage()` with `MessagePlugin.show()` and `MessagePlugin.hide()`.
- Use `player.errorText(event)` in place of `PlaybackErrorMessage.forError` for translated errors and subtitle warnings.
- Phone, tablet, desktop and TV show one translated error panel with a support code and no engine message.
- The player emits `stalled` after three seconds without data.
- Styled subtitles use `nomercy-libass` 0.20.0 from `repo.nomercy.tv`.
- A subtitle file that exceeds the device limit reports `video:subtitles/too-large` and the video keeps playing.

### Fixed

- With `RepeatState.ONE`, a video starts again when it ends. It moved on to the next title.
- A title picked as another one ends is no longer skipped by the automatic next.
- Resuming a live transcode waits for the encoder to buffer past the requested start.
- Closely spaced time updates no longer trigger the same segment boundary twice.
- Restoring audio or subtitles no longer overrides a later selection.
- An automatic subtitle choice no longer replaces the viewer's saved preference.
- Subtitle choices, including off, and manual quality choices survive titles without a matching track or level.
- Changing titles clears old chapters, preview images, segment loops and track menus.
- An empty `subtitleCue` clears the previous line in custom overlays.
- The seek bar waits for a known length before accepting taps or drags.
- Live streams can have an unknown length. Large saved positions no longer overflow on resume.
- Selecting the same subtitle file keeps the current download. You can retry a failed download.
- Subtitle URLs can contain spaces. Invalid WebVTT reports `subtitle:sidecar-parse-failed` and playback continues.
- Closed captions appear as one block at the bottom center of the picture.
- TV now draws subtitles and content supplied through player slots.

### Security

- Use `CastSignIn` to handle receiver sign-in. A refusal returns `sign-in-failed`.
