# Changelog

## [Unreleased]

- Buttons, keys, double taps, TV previews and labels follow the current skip distance.

### Fixed

- Resuming a live transcode now waits for the encoder to buffer past the requested start position.
- Closely spaced time updates no longer trigger the same segment boundary twice.
- Restoring subtitles or audio on a time update no longer overrides a later track selection.
- Subtitle choices, including off, and manual quality selections survive titles without a matching track or level.
- Changing titles clears old chapters, preview images, segment loops, cues, and track menus.
- The previous chapter buttons of the TV, Compose and SwiftUI chrome go to the chapter before up to 3 seconds into a chapter, as `previousChapter()` does. They used 1.
- A failure shows on one panel; the message band no longer repeats it.
- Phone, tablet, desktop and TV show the translated playback sentence and support code without the engine message.
- Subtitle load warnings use the same translations as playback errors.
- Use `player.errorText(event)` in place of the deprecated `PlaybackErrorMessage.forError`.
- The seek bar waits for a known length before a tap or drag can move playback.
- An open live stream can have an unknown length. Oversized saved positions no longer overflow on resume.
- Selecting the same subtitle file keeps the current download. A failed file can be tried again.
- Subtitle addresses can contain spaces. A non-WebVTT response warns with `subtitle:sidecar-parse-failed` and playback continues.
