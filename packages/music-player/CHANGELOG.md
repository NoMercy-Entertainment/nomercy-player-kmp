# Changelog

## [0.4.0] — 2026-12-30

### Breaking

- Return `NMMusicPlayer` from overrides of `setup()`, `addPlugin()`, `registerStream()` and `unregisterStream()`.
- Add `opts: LoadOptions` to `playItem(id)` overrides and pass it to `super.playItem(id, opts)`.
- In Swift, pass `storage: nil`, `fetcher: nil` and `platform: UnconfiguredPlatform.shared` to `nmMusicPlayer()` or `NMMusicPlayer` for the defaults.

### Added

- Pass `MusicSubsystems` with a `similarityEngine` to `setup()` and call `similar()` for tracks like the current one.
- Tracks can use a source `offer` for playback, gapless transitions and crossfades.
- `bitPerfect(true)` requests unmixed playback on compatible Android USB outputs. The request is on by default.
- Read `bitPerfectState.value.isActive` to check the output and `reason` to explain why it changed.
- `bitPerfectState` accounts for fades, effects, speed changes and loss of audio focus.
- Listen for `waiting` when playback needs data and `stalled` after three seconds without data.
- Read `durationSeconds` on `beforeCrossfade` and `crossfadeStart` for the fade length in seconds.
- Use `player.errorText(event)` to show translated playback errors and warnings.

### Changed

- Rewind, forward and system controls follow `seekStep`. Set it in seconds at setup or during playback.
- The player prefers a lossless track when the output can play it unmixed.
- When the audio output changes, the player checks the offer again and avoids switching files during a fade.
- Android music playback uses the system mixer without audio offload.

### Fixed

- A track picked as another one ends is no longer skipped by the automatic next.
- A flat equalizer leaves audio samples unchanged.
- `audioTrack()` reports the playing track when known. Listen for `audioTrack` when it changes.
- Crossfade failures keep their original error code.

### Security

- Configure `auth.mediaOrigins` for tracks that need `auth.bearerToken`, including the next track in a crossfade.
