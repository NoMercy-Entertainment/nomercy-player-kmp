# Changelog

## [Unreleased]

### Fixed

- A failure shows on one panel; the message band no longer repeats it.
- Every error code of the contract has its own words on the panel, with the web player's words where it has them.
- The seek bar waits for a known length before a tap or drag can move playback.
- An open live stream can have an unknown length. Oversized saved positions no longer overflow on resume.
- Selecting the same subtitle file keeps the current download. A failed file can be tried again.
- Subtitle addresses can contain spaces. A non-WebVTT response warns with `subtitle:sidecar-parse-failed` and playback continues.
