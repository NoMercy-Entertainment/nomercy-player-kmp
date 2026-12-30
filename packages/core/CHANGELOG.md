# Changelog — tv.nomercy:nomercy-player-core-kmp

Build your app again with this version.

The published coordinate is `2.0.0-rc.1`. Everything below is unreleased work on top
of it, and the breaking entries are the ones a consumer has to act on: the KMP trio
is consumed by `nomercy-app-kmp` and by the acceptance consumers, which resolve the
published artifact rather than a composite build, so a signature that changes here
is a compile error there the moment the next version is published.

Signatures are read from the checked-in `api/` dumps rather than remembered, because
a Kotlin data class rewrites `copy`, `componentN` and its constructor whenever a
field is added — those are binary-breaking and source-safe, and they are not listed
individually. What is listed is what a consumer can actually name.

**This list is not the verification.** A dump diff cannot tell a rename from a
changed signature from a deletion — a class that merely gained a member loses its
old declaration line and reads as removed — and it cannot see whether any consumer
touches the thing. The check that can fail for the right reason is: publish to
mavenLocal, bump `nmPlayer` in `nomercy-app-kmp`, and compile the app and the
acceptance consumers. Until that has run, treat every entry here as a lead, and
assume the `ui-compose` surface in particular has more movement than is written
down: it is the module `nomercy-video-player-compose` publishes, it changed more
than any other during this campaign, and it is not covered below.

## [Unreleased]

- Pausing while the first title opens still lets the player report when it is ready.
- Rapid skips count from the last requested position.
- A title interrupted by a lost connection resumes at its position when the network returns.
- Pressing play after a title failed halfway goes on where it stopped.
- The player reports playPending so controls offer Pause while a title opens for playback.
- Set the skip distance at setup or during playback, including on the lock screen.

### Fixed

- Recovery and replay reopen the title you loaded even when another title is selected in the queue.
- Pressing pause while a title opens keeps it paused when it is ready.
- Android warns when Media3 skips a sound or picture sample that is too large for the decoder.
- A missing file fails on the first request unless it is still being made or was already playing.
- A failed title reports its error once.
- Playback resumes automatically when the engine recovers from a lost connection.
- A failed title stops playback and the lock screen shows the error on Android.
- Pausing hides the waiting circle until you resume, but keeps it visible while a title opens.
- The event inspector no longer forces a layout while Compose is updating the list, which could crash the player.
- `beforeLoad` now includes the saved start position that the engine will use.
- Subtitle and chapter parsers skip cues with infinite or undefined timestamps.
- A refreshed offer no longer reopens a failed file under a different source ID.
- A decoder with an unknown HEVC profile no longer advertises HDR without evidence of 10-bit support.
- Desktop HLS playback now reports the manifest URL once when the stream opens.
- Desktop playback reports a source error at the configured limit for consecutive missing segments, even if audio continues.
- A late play refusal still emits `playPrevented` and leaves the replacement item playing.
- A refused play now pairs its `play` event with one `pause` before `playPrevented`. Silent requests emit only the refusal.
- `ready` now fires once at setup. Use `mediaReady` for individual loads.
- Stopping during a load prevents a late start.
- Disposing the player stops playback and cancels pending play requests.
- `seekToIndex()` opens and plays the title, as on web. Before, it only moved the place in the queue.
- Removing the current item opens the next one, and a paused player stays paused.
- Opening the current item again emits `item` before its chapter announcement.
- On Android, startup server errors such as HTTP 500 reach the player without extra Media3 retries.
- Android asks for a refused or missing playlist once. Before, it asked up to eight times. An expired token is still refreshed.
- Android waits the time a busy server names before it asks again.
- The next title starts in the audio language that was picked, also when its tracks have another order.
- A failure that mpv or a media element does not explain has the reason `unexplained_error`, not an empty one.
- When no version of a title plays, the error names the codec if the offer names it.
- `level-switched` and `stream:level-switched` come on Android, Apple and desktop when another quality plays. `level` is the index in `qualityLevels()`.
- On desktop, a skipped middle segment no longer turns a slightly short title into a missing-media error.
- Apple reports `source_missing` when refused segments cut a finished title short.
- Apple updates `duration()` before sending `duration`, including when the first length arrives after metadata.
- Apple reports `core:media/decode-skip` when playback continues after a logged decode error.
- Apple identifies sound decoder failures and reports `unexplained_error` when the decoder is unknown.
- Apple and desktop reject an empty finished playlist with `core:media/empty-playlist` before opening it again.
- An HLS title starts on a slow line on Android, in the quality the line carries. Before, the player could ask for the first piece again and again and show no picture.
- On an uneven line the quality no longer goes up and down all the time on Android.
- `time()` stands still while the player waits for data, and is 0 after `stop()`.
- Buffering clears when playback stops, an item fails, a fatal error occurs or the player closes.
- Invalid seek and start times no longer move the playhead. The buffer bar keeps updating while paused.
- Play retries a failed open. A decoder error during a server outage keeps the connection retry time.
- A missing last segment lets the buffered picture play up to the gap. Seeking back can play that stretch again.
- Live streams keep an unbounded length out of time updates. Empty DRM licenses fail with `core:drm/license-empty`.
- Apple reports audio-only decoder failures against sound.
- The queue methods obey `source` and `silent`: `source` is on the queue event, `silent` sends none. The new `queue:mutated` event follows every change.
- `audioTrack(index)`, `subtitle(index)` and `quality(index)` pick by position, as on web. The forms that take the track or level stay.

### Breaking (0.4.0)
- `fullscreen()`, `pip()` and `theater()` answer a named state, as web does, not a `Boolean`. Change `player.fullscreen()` to `player.fullscreen() == FullscreenState.ON` (`PipState`, `TheaterState` likewise).
- `addSubtitleTrack()` answers the added track, as web does, not `Unit`. A function declared `: Unit = player.addSubtitleTrack(track)` needs a block body.
- `PlaybackMetrics.droppedFrames` and `totalFrames` are `Double?`: null where the engine cannot count them. Write `?: 0.0` to read them as before.
- `PlayerContext.queue` and `backlog` are typed `PlayerMediaList`, and `streamFactories` is typed `PlayerStreamRegistry`, because an app can replace them. Change a written `MediaList` or `StreamRegistry` type to the new one.
- The television's `ReceiverCommand` has two new types, `SetActiveTracks` and `SetPlaybackRate`. An exhaustive `when` over it must handle them.
- `qualityLevels()` leaves out the renditions this device refuses. `includeUnsupported = true` lists them with the reason.
- The constants of `MpvVideoBackend` are private.

### Added (0.4.0)
- Queue event payloads: `source`.
- `QualityLevel`: `supported` and `refusal`.
- `GoogleCastLoad` and `ReceiverCommand.Launch`: the queue and more. `ReceiverStateEvent`: more state.
- `PlayerConfig`: `auth` and `audioFocus`. `AuthConfig`: `mediaOrigins`. `PlayerErrorEvent`: `reason`.

### Changed (0.4.0)
- `PlayerConfig(auth = ...)` is read: token, headers, address rewrite and refresh. The token goes only to `auth.mediaOrigins`. Apple and desktop engines check the first address only: a variant a playlist names on another origin gets the token from the engine.
- The subtitle engine is nomercy-libass 0.20.0, from `repo.nomercy.tv`.
- Some failures now carry the code web gives. The `reason` stays the same, so an app should decide on the reason, not on the code. Old string for each of these was `media/decode-fatal-all`:
  - A cut-off or corrupt source (`source_corrupt`): now `core:media/decode-fatal-all`.
  - A format this device cannot play: now `core:media/decode-fatal-all`.
  - A refused viewer (403, `access_denied`): now `core:auth/forbidden`.
  - A redirect loop or another server fault (`server_error`): now `core:stream/server-error`.
  - A line that stops for good during playback (`network_unreachable`): now `core:network/stalled`.
  - A playlist that never arrived, such as a name not found, a refused certificate or refused plain http: now `core:stream/playlist`.
  - A failure nobody can name keeps `media/decode-fatal-all`.
- A refused certificate and refused plain http end at once on Android, with no retry. A server name that is not found while loading ends within about 30 seconds.
- A slow line is warned about after 5 seconds of waiting added up over the title, as web counts it.
- A title that gives up while it plays now sends `pause` and then `itemFailed`. If the line comes back and the engine plays on, `play` is sent again.
- A title that fails while it loads, from an error of the engine, now sends `itemFailed` too and is no longer marked as playing. No `pause` is sent for it.
- `play()` while a load is still open waits for that load, as in web. A `pause()` or `stop()` during the wait wins, and a load that a `beforeLoad` listener dropped answers `playPrevented` with `nothing-loaded`.
- A length that changes after the title opened now sends `durationchange`.
- After a title ends, `playState` is `paused`, not `playing`. No `pause` is sent for it, and `togglePlayback()` plays again.
- A seek past a known length lands on the end. A live or unknown length is not limited.
- `CHAPTER_RESTART_SECONDS` (3) is the restart window of `previousChapter()`, unchanged from 0.3.7.
- Arrow keys, media keys, TV arrows and the system's skip buttons move 10 seconds, the same as `rewind()` without a number. They moved 5.
- A title whose load a `beforeLoad` listener refused is not played.
- An `error` frame from a television reaches the app as `cast:command/refused`, and the local-network cast plugin raises `cast:error` like the Google Cast plugin.
- `transferTo()` with a target of kind `airplay` opens the platform's route picker.
- The player's internal wiring (`context`, `bridge`, `state` and the like) is marked `@InternalPlayerApi`. Using it warns.
- Deprecated, still working: `pluginList()` (use `plugins()`), `transferToExternal()` (use `transferTo()`), `message()` and `clearMessage()` (use `MessagePlugin`).

### Changed
- Automatic video quality rises sooner on Android and desktop when the connection and buffer have room.
- On unmetered connections, Android can reload the end of the buffer in higher quality. Live streams and viewer picks keep their buffer.
- `CastSenderOptions.resumeLocalOnDisconnect` now defaults to `true`, matching web core 2.10.1: a viewer whose receiver drops off resumes locally at the receiver's last position. Pass `false` to keep the old behavior.

### Added
- Music and video players now explain errors and warnings in the viewer's language with `errorText`.
- A picture that stands while its data is already here is told as a warning `core:media/stalled` (`source_corrupt`) after 5 s and ends with that error after 45 s, as in web.
- Music: `waiting` and `stalled`, as in web. Video and music raise `stalled` on every engine after 3 s without data.
- Music: `beforeCrossfade` and `crossfadeStart` carry `durationSeconds`, the same unit as on web.
- Android: the film waits while the screen changes its refresh rate. `screenChangeLimitMs` on the video backend is the longest wait, 2000 by default.
- Source offers: `fileId` on a source and on `source:chosen` and `source:switched`; `SoundOutputFacts.mixChannels`; `REASON_CODES`, `reasonTextKey`, `reasonOfStatus`, `Verdicts`, `NamedVerdicts`.
- Video: `replaceSidecarTracks()` and the `previews` event; a cast of an item with only an offer sends the url of its source.
- A subtitle the player picks by itself is no longer saved as the choice of the viewer.
- `next()` skips an item that answers 404 or 410 (`itemSkipped` with `{ item, status }`), refreshes auth once on a 401, and raises a fatal error on a live-server 5xx. Android only for now.
- `TabLeaderPlugin`, as in web core 2.14.1: option `takeOverOnPlay` (a `play()` in a player that does not lead takes the lock; a `remote` play never does), option `scope` (players with the same scope and lock key lead and lose together), and `takeOver()`.
- `LeaderLock.steal`, `LeaderLockRequest.onStolen` and `TransportCommands.pause(source)`, each with a default, so an existing implementation still compiles.

### Changed
- `TabLeaderPlugin`: players in one app now lead together by default. Give each its own `scope` to keep one playing at a time.
- `TabLeaderPlugin` pauses with source `remote` after losing the lock, pauses a `play` in a player that does not lead, and takes the lock when the screen becomes visible. A player that lost the lock waits in line again.

## [0.2.24]

### Fixed

- The spectrum analysis no longer stalls music playback on weak devices. It runs on its own low-priority thread and allocates no per-frame arrays. The frame API is unchanged.

## [0.2.23]

### Added

- `SharedHttpClient.addInterceptor` and `removeInterceptor` let a host run an OkHttp interceptor on every request the engine makes.

## [Unreleased]

### Breaking

- `uk.co.caprica:vlcj` is gone. The JVM target binds libVLC directly through its C
  API, and the two desktop backends take `VlcInstance` where they took
  `MediaPlayerFactory`: `VlcjVideoBackend(MediaPlayerFactory)` is now
  `VlcjVideoBackend(VlcInstance)`, `VlcjAudioBackend`'s defaulted parameter changed
  the same way, and `VlcjVideoBackend.embeddedPlayer` answers `VlcMediaPlayer`
  instead of `EmbeddedMediaPlayer`. `VideoSurface` in `nomercy-video-player-compose`
  moved with it. An app that builds its surface with `VideoSurface(backend)` — which
  is every app in this repository — needs no change; one that reached for a vlcj type
  does. `BundledVlcDirectoryProvider` is gone too: it implemented a vlcj interface,
  and the payload it pointed at is now read by the loader directly, in the same
  order and with the same fallback to a system install.

  Why: vlcj 4.11.0 and vlcj-natives 4.8.3 both declare GPL v3 on Maven Central, and
  Apache-2.0 combines into GPLv3 rather than the reverse — so the published JVM
  artifact was arguably a GPLv3 work carrying an Apache-2.0 licence file. libVLC
  itself is LGPL-2.1-or-later and was never the problem. Behaviour is unchanged;
  see THIRD_PARTY_NOTICES.md.
- `SubtitleStyle` (`tv.nomercy.player.core.events`) was rewritten to the web's own
  nine fields and names, replacing six. `color` and `opacity` are gone as such and
  `fontSize` changed from `Double?` to `Int`. A consumer reading those three by name
  no longer compiles. Nothing in `nomercy-app-kmp` referenced them — its subtitle
  menu carries its own `TextTrackStyle` — so the migration cost today is zero, and
  the change is what makes the native style menu and the web's agree at all.
- `CueParser` became `CueParser<T>` and cue payloads are `Cue<T>`, matching the web's
  `ICueParser<T>`/`CueList<T>` which the port had flattened. The flat `CueEvent`
  remains for the subtitle/chapter crossing. Collapsing the generic away had cost
  enhanced-LRC word timing, sprite-VTT rectangles and WebVTT `align`/`line`/`size`
  cue settings — three formats losing their payload to one narrowing.
- `PlayerConfig` gained `hdrOnSdr`, `wakeLock` and `onOffline`. Source-compatible in
  Kotlin (all defaulted) and **not** source-compatible in Swift: a Kotlin default
  does not survive into the generated ObjC header, so every added field becomes a
  required argument at an Apple call site.

### Added

- Screen-aware quality: `SizeAbrConstraint` caps the ladder to the space the picture
  is drawn in, and `MediaBackend.surfaceSize` reports it. On desktop this stopped a
  ~740px pane pulling a 3840x1666 rendition.
- `HdrOnSdrFallback` and the HDR decision path, with a real per-platform display
  probe rather than a stub.
- `ActionSource.PLATFORM`, so a pause the platform asked for is distinguishable from
  one a viewer asked for.
- Built-in cue parsers (`lrc`, `vtt`, `sprite-vtt`) seeded on the registry at
  construction, and `PluginHost.resolveCueParser` so a plugin reaches the host's
  registry instead of keeping a private one.

### Fixed

- `StateController` recomputed its snapshot on fourteen events and `Duration` was not
  one of them, so a loaded, not-yet-playing item reported `duration = 0` to every
  chrome: no progress, no chapter markers, every scrub position mapping to the start.
  It corrected itself on the first play tick, which is why it survived.
- The same snapshot built thirteen fields and omitted `bufferState`, so the buffering
  spinner a chrome drives could not appear through any stall.
- `bufferState` was only ever cleared by `canplay`, a rule borrowed from a media
  element that re-fires it after every stall. libVLC announces it once per item, so a
  desktop stall never cleared — measured as `STALLED` for eighty seconds of a film
  playing at full rate. A position that keeps advancing now clears it.
- `BackendBridge` listened to ten of the twelve canonical backend events. `ERROR` was
  not one, so every engine failure — and the HDR-unplayable refusal on all three
  platforms — announced into nothing.
- `TimeController.checkItemEndingSoon` had no caller outside its own test, so the
  auto-advance hand-off window, the preload head start and the up-next card were idle
  on every platform.
- `ChapterController` was instantiated nowhere but its own test; `chapters(list)` set
  the track directly and bypassed it, so chapter gap-fill never ran and `Chapters` was
  never emitted at all.
- `MediaBackend.buffered()` is a walk from the playhead, not the furthest buffered
  end, and the walk is now the interface default so an engine reporting ranges cannot
  get it wrong. With ranges `[0,90]` and `[3500,3600]` and the playhead at 5, the old
  answer promised an hour of buffer across a hole.
- The engine's own play and pause were never bridged, so any stop the player did not
  cause — audio focus lost to a call, headphones pulled, an OS media key — reached no
  consumer, and the chrome, the notification and every other device on the account
  went on showing playing.
- Volume reached the engine as the raw slider position: `perceptualGain` existed
  nowhere, so the same slider was audibly louder on every native platform than on the
  web. A level arriving while muted also overwrote the level to return to, which is a
  bug the web had already fixed and the port reintroduced.
- `parseVtt` split on the literal `"\n\n"`. A CRLF file therefore arrived as one block
  whose body was the rest of the document, and — a second, independent defect in the
  same function — a separator line carrying a space or a tab merged two cues and
  swallowed the second.
- `HDR_UNPLAYABLE` is a declared code now that the vendored contract carries it.
