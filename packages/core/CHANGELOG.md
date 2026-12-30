# Changelog — tv.nomercy:nomercy-player-core-kmp

## [0.4.0] — 2026-12-30

### Breaking

- Rebuild your app and its plugins with the new player libraries.
- If you set `auth.bearerToken`, also set `auth.mediaOrigins`. Without the list, the player sends no bearer token.
- `setup()` returns the player. Return `ComposedPlayer` from overrides and use a block body for wrappers that return `Unit`.
- In Kotlin, pass `mutationGuards` by name to `PlayerConfig` and `copy()`. The old position now sets `startBitrateLimit`.
- In Swift, pass `seekStep: 10.0` when you create `PlayerConfig` or `PlayerState` to keep the default skip distance.
- In Swift, use `let defaults = player.options()` to fill new `PlayerConfig` arguments such as `liveSync` and `startBitrateLimit`.
- In Swift, pass `source: nil` for queue events with no caller and `reason: nil` for errors with no known reason.
- When building tracks in Swift, supply `windows` for subtitles and `sampleRateHz` and `bitDepth` for audio.
- When building a `QualityLevel` in Swift, pass `supported: true` and `refusal: nil` for a playable level.
- Read `PlaybackMetrics.droppedFrames` and `totalFrames` as `Double?`. Use `?: 0.0` only if you want to count unknown values as zero.
- Use `PlayerMediaList<PlaylistItem>` for `PlayerContext.queue` and `backlog`. You can still create both with `MediaList()`.
- Use `PlayerStreamRegistry` for `ComposedPlayer.streamFactories`. You can still create it with `StreamRegistry()`.
- The `MpvVideoBackend` constants are private. In Java, use your own constants, such as `1000.0` for `MILLIS_PER_SECOND`.
- Add `opts: ActionOptions` to overrides of `queue(items)`, queue edits and `seekToIndex()`.
- Pass the comparator inside `queueSort(comparator)`. A trailing lambda no longer binds to the comparator.
- Add `opts: LoadOptions` to overrides of `playItem(id)` and `playNow(items, startId)`.
- In Swift, pass `ActionOptions` for queue edits and `LoadOptions` for `playItem()`, `playNow()` and `QueueController.item()`.
- In Swift, pass `androidReceiverCompatible: false` and `credentials: nil` to `CastConfig` for the default receiver settings.
- In Swift, supply a `focusLost` callback to `AudioFocusPlugin`.
- In Swift, add `sources: []` to `LoadOptions` when you have no source list.
- Pass `onSignal` by name inside `AuthFetch(...)`. In Swift, pass `policy: nil` for the default retries.
- `qualityLevels()` hides unsupported levels. Use `qualityLevels(includeUnsupported = true)` to see `supported` and `refusal`.
- Add `includeUnsupported: Boolean` to `qualityLevels()` overrides. Pass `false` in Swift for playable levels only.
- `seekToIndex(1)` opens and plays the first item. Use `item(id, autoplay = false)` to open a title paused.
- Removing the current loaded item opens the next item and preserves pause. Remove any extra call to `next()`.
- If the current item is last, removing it opens the previous item or stops playback when the queue is empty.
- Listen for `ready` once at setup and `mediaReady` for each load.
- `playState()` returns `PlayState.LOADING` while a title opens, also when it opens to wait. Show Pause while `PlayerState.offersPause` is `true`.
- In Swift, pass `playPending: false` when you create `PlayerState`.
- Read the resume point in seconds from `beforeLoad.data.startAt`. It now includes saved progress when no explicit start overrides it.
- For a seek past the known end of a recorded title, use `beforeSeek.data.time` as the target in seconds. It now stops at the end.
- Match playback failures by `reason`. Unclassified engine failures keep the old `media/decode-fatal-all` code.

### Added

- Set `PlayerConfig.seekStep` in seconds or call `seekStep(seconds)` during playback. The default is 10 seconds.
- Read `seekStep()` or listen for `seekStep` to update controls, including lock screen controls.
- Supply `eventBus`, `mediaList`, `cueParserRegistry`, `streamRegistry`, `lifecycleRegistry` or `pluginRegistry` at `setup()`.
- Use `retryPolicy` for requests without their own retry settings.
- `resolveCustomStream()` uses the most recently registered matching custom factory.
- Plugins can read `playerOptions()`, `hostSeekStep()`, `live()`, `baseUrl()` and `sourceUrl(item)`.
- `t()` accepts a plugin or its manifest.
- `capabilities()` reports what the current device can play. `judge(source)` gives a verdict for each part of a source.
- `PlaylistItem.offer` lets the player choose a compatible version and try another if it fails. Items with just a `url` still work.
- After `server_error` or `source_protected`, the player warns and tries one other source if available.
- Set `videoCodecOrder` to rank codecs for otherwise equal pictures.
- `sourceRequester` can prepare a version at `startSeconds` or return a new offer with a refusal.
- `source:chosen` and `source:switched` include `fileId` when available.
- A refreshed offer skips the failed version even if its ID changes. Other renditions of that file can still play.
- A switch to another source keeps the playback position, including seeks made while the server prepares it.
- `source:refused` identifies the failed part when known. `source:switched` explains the switch in `because`.
- `core:media/nothing-left` gives the reason and the codec when known. An unanswered request can give `system_no_answer`.
- The player checks the offer again when the screen, audio output or device load changes.
- `deviceMoveIntervalMs` limits how often the player switches sources after device changes. It defaults to 30 seconds.
- `MeasuredMemory` remembers startup failures for the same format and output after two different files fail.
- Supply storage to keep measurements across sessions. A success clears a refusal and the player checks again after seven days.
- `Verdicts` and `NamedVerdicts` group the results by part. `REASON_CODES` groups reasons by category.
- `SoundOutputFacts.mixChannels` reports how many channels the mixer keeps.
- `AudioTrack` reports `sampleRateHz`, `bitDepth` and `isLossless`.
- `liveSync` controls `targetLatency`, `maxCatchUpRate` and `forwardBuffer` for live streams.
- Set `madeWhilePlaying = true` on a live transcode so the player waits for segments still being created.
- Android can catch up to a live stream at up to 1.05 times normal speed when the playlist has program timestamps.
- `startBitrateLimit` sets the initial video bitrate limit in bits per second. It defaults to 5,000,000.
- `recoveryLimits` controls how long to retry sign-in, missing data and damaged media. Set it again after `PlayerConfig.copy()`.
- `playItem()` and `playNow()` accept an ID, an item, a zero-based index or a predicate.
- `queueAppend()`, `queuePrepend()` and `queueInsert()` accept a single item or a list.
- `loadQueue(url)` can read a plain playlist without a custom parser.
- Queue events include `source`. `silent = true` suppresses the individual events, while `queue:mutated` still signals a change.
- `audioTrack(index)`, `subtitle(index)` and `quality(index)` select by position. You can still pass a track or level.
- `errorText()` explains errors and warnings in the selected language or the device language.
- Read `reason`, `part` and `facts` for details. Error events also report `where`, `traceId` and repeat `count` when available.
- Use `reasonTextKey()`, `reasonOfStatus()` and `partOfReason()` to interpret failures.
- `PlaybackWatch` tracks silence, black frames and dropped frames when the engine can measure them.
- `playbackReport().asText()` summarizes device capabilities, offers, switches, errors, events and measurements.
- `GoogleCastSession` and `AndroidGoogleCast` support sending media to a receiver. Set `cast.receiverApplicationId` to choose the receiver.
- `GoogleCastLoad` carries the queue, position, artwork, episode details, tracks and active track IDs.
- Set `cast.androidReceiverCompatible` to use an Android TV receiver and `cast.credentials` to provide sign-in data.
- The sender follows title changes on the receiver and can change tracks, speed and volume.
- Use `disconnect(stopReceiver = false)` to leave a Google Cast receiver playing.
- `CastException` reports a code and reason for a failed connection, command or session.
- Use `FakeDeviceHost` and `scriptedEngineFailure()` to test device choices and playback failures.

### Changed

- Arrow keys, media keys and system skip buttons now move 10 seconds by default. Set `seekStep = 5.0` for five seconds.
- `audioFocus` defaults to `true`. Set it to `false` if your app handles calls, competing audio and disconnected headphones.
- Background playback can release the video decoder while audio continues. Set `pauseWhenHidden = true` to pause instead.
- `play()` waits for an open load. A later `pause()` or `stop()` takes priority.
- If a `beforeLoad` listener cancels the load, a waiting `play()` reports `playPrevented` with `nothing-loaded`.
- A refused `play` emits one `pause` before `playPrevented`. A silent request emits only the refusal.
- A failure during playback sends `pause` before `itemFailed`. A failed open sends `itemFailed` without `pause`.
- At the end of a title, `playState()` returns `PlayState.PAUSED` without a `pause` event. `togglePlayback()` replays it.
- A change in length after opening emits `durationchange`.
- Android and desktop raise video quality sooner when bandwidth and the buffer allow it.
- On unmetered connections, Android can replace buffered segments at higher quality for recorded titles in automatic mode.
- Android waits up to 2,000 ms for a display refresh rate change. Set `screenChangeLimitMs` on the video backend to change the wait.
- Desktop playback uses hardware decoding when available and can retry a file with software decoding.
- Windows now uses a build of `libmpv` with HDR conversion support.
- The player warns about a slow connection after five seconds of accumulated waiting.
- A frozen picture with data available warns with `core:media/stalled` (`source_corrupt`) after five seconds and fails after 45 seconds by default.
- Corrupt or unsupported media reports `core:media/decode-fatal-all`. Missing media reports `core:stream/media-absent`.
- For engine failures without a code, HTTP 403 maps to `core:auth/forbidden` and server errors or redirect loops map to `core:stream/server-error`.
- A lost connection during playback reports `core:network/stalled`. An unreachable playlist at startup reports `core:stream/playlist`.
- A receiver refusal reports `cast:command/refused`. Local network and Google Cast send `cast:error`.
- Replace `transferToExternal()` with `transferTo()` and an `airplay` target to open the system route picker.
- Replace `pluginList()` with `plugins()`. Access to internals such as `context`, `bridge` and `state` now warns.

### Fixed

- `mediaReady` arrives before `playing` even if you call `play()` during a load.
- Pausing during the first load keeps playback paused and still delivers `mediaReady`.
- `dispose()` stops playback and cancels pending requests. Stopping during a load prevents a late start.
- A late `playPrevented` no longer pauses a replacement title.
- Reopening the current item emits `item` before its chapters.
- Recovery and replay reopen the loaded title even if the queue points elsewhere.
- After a connection loss, playback resumes at the interrupted position and emits `play` when the engine recovers.
- `play()` retries a failed open or resumes a failed title where it stopped.
- Android keeps playing when two `play()` calls come at the same moment.
- A failure is reported once and reaches the Android lock screen.
- The lock screen starts over with a title that repeats.
- Live streams can recover from a decode error without ending playback.
- A decoder error during an outage no longer cuts the connection retry short.
- Rapid skips start from the last requested position.
- A paused seek or a one-second jump updates the displayed time immediately.
- Invalid seek and start times no longer move playback. Live streams keep unknown lengths out of time updates.
- `time()` stops advancing while buffering and returns zero after `stop()`.
- Buffering clears on stop, failure or disposal. Pausing hides the spinner after opening and keeps the buffer bar up to date.
- Audio language follows the viewer's choice across titles even when tracks change order.
- Subtitle and chapter parsers skip cues with invalid timestamps.
- `level-switched` and `stream:level-switched` report the playing index in `qualityLevels()` on Android, Apple and desktop.
- Keyframe-only variants no longer appear as playable qualities.
- A missing file fails on the first request unless it is still being made or playback already started.
- The player can skip isolated missing segments, including the first one.
- When the player skips damage in a file, it warns with `core:media/decode-skip`.
- If the last segment is missing, buffered video plays up to the gap and can be replayed.
- An empty finished playlist fails with `core:media/empty-playlist`.
- An empty DRM license fails with `core:drm/license-empty`. Missing playback keys give `core:media/no-key`.
- Android starts HLS on slow connections and avoids repeated quality changes on uneven connections.
- Android uses video timestamps to keep HLS resumes in sync when audio segment lengths are inaccurate.
- Android reports startup server errors immediately and honors `Retry-After` when a server asks it to wait.
- Android avoids repeated requests for missing or refused playlists and still refreshes expired sign-in data.
- Android stops on certificate or cleartext refusals and limits startup retries for unresolved hosts to about 30 seconds.
- Android warns when the decoder skips an oversized sample and avoids false damage warnings for variable frame rates.
- Android no longer assumes HDR support for an unknown HEVC profile without evidence of 10-bit decoding.
- Android player calls that take a `Context` install the application context for that process.
- Clearing an Android notification no longer stops active playback.
- If Android refuses to start background playback, the player reports `plugin:media-session/service-refused`.
- Apple updates `duration()` before sending `duration` and stops reporting a finished stream as live.
- Apple reports `source_missing` when refused segments cut a finished title short.
- Apple identifies audio decoder failures and reports `core:media/decode-skip` when decoding continues after an error.
- Unknown decoder or engine failures report `unexplained_error`.
- Desktop HLS sends `stream:manifest-loaded` once with the manifest URL.
- Desktop playback stops at the configured number of consecutive missing segments even if audio continues.
- Desktop playback ignores late events from a previous title and avoids false missing-media errors after a skipped middle segment.
- Desktop retries a failed engine download on a later load.
- Calls to a released desktop engine no longer hang.
- Desktop playback sends each request header separately.
- The Compose event inspector waits for layout before scrolling.

### Security

- Set `auth.mediaOrigins` when you set `auth.bearerToken`. Without the list, the player sends no bearer token.
- Include each extra origin that needs the token. The player includes the origin of `baseUrl` automatically when the list is set.
- Apple and desktop engines check the initial media URL. Use trusted playlists and media origins.
- Use `auth.mediaAuthorization` to supply authorization per media URL instead.
- `PlayerConfig.auth` also applies `headers`, `transformUrl` and `refreshOnUnauthenticated`.
- Set `recoveryLimits.signInSeconds` to limit sign-in retries during playback. The default is 40 seconds.
- Error messages, causes, events and playback reports hide sign-in data.

## Changes through 0.3.7

### Added

- `next()` skips an item that answers 404 or 410 (`itemSkipped` with `{ item, status }`), refreshes auth once on a 401, and raises a fatal error on a live-server 5xx. Android only for now.
- `TabLeaderPlugin`, as in web core 2.14.1: option `takeOverOnPlay` (a `play()` in a player that does not lead takes the lock; a `remote` play never does), option `scope` (players with the same scope and lock key lead and lose together), and `takeOver()`.
- `LeaderLock.steal`, `LeaderLockRequest.onStolen` and `TransportCommands.pause(source)`, each with a default, so an existing implementation still compiles.

### Changed

- `CastSenderOptions.resumeLocalOnDisconnect` now defaults to `true`, matching web core 2.10.1: a viewer whose receiver drops off resumes locally at the receiver's last position. Pass `false` to keep the old behavior.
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
