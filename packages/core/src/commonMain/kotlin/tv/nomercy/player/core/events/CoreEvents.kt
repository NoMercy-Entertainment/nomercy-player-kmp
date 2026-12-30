// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.events

import tv.nomercy.player.core.device.SourceChosen
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceRefused
import tv.nomercy.player.core.device.SourceSwitched
import tv.nomercy.player.core.player.ActionOptions

/** Every event of the base map. The name of a key is web's name; the payload type rides on the key. */
@Suppress("TooManyFunctions", "LargeClass")
public object CoreEvents {
	/**
	 * User activity state change. `active: true` when the user moves the
	 * pointer, touches the screen, or presses a key; `active: false` after the
	 * `inactivityMs` timeout while playing. Emitted by the player's own
	 * activity tracker (see `bumpActivity()` / `activityTracking()`); the
	 * container's `.active` / `.inactive` classes follow it automatically, so
	 * UI show / hide is plain CSS. A UI plugin with a richer state machine can
	 * take over emission via `activityTracking(false)`.
	 */
	public val Activity: EventKey<ActivityPayload> = EventKey("activity")

	/** The active sound output changed. A null deviceId means the system default. */
	public val AudioOutputChanged: EventKey<AudioOutputChangedPayload> = EventKey("audioOutput:changed")

	/** A device change refreshed the list of available sound outputs. */
	public val AudioOutputsChanged: EventKey<AudioOutputsChangedPayload> = EventKey("audioOutputs:changed")

	/** The active audio track changed. */
	public val AudioTrack: EventKey<AudioTrackPayload> = EventKey("audioTrack")

	/** A listener refused the change of audio track. */
	public val AudioTrackPrevented: EventKey<AudioTrackPreventedPayload> = EventKey("audioTrackPrevented")

	/** The audio track went to the default or to a choice of the viewer. */
	public val AudioTrackState: EventKey<AudioTrackStatePayload> = EventKey("audioTrackState")

	/** Sign-in failed. */
	public val AuthFailed: EventKey<AuthFailedPayload> = EventKey("auth:failed")

	/** A new sign-in token was fetched. */
	public val AuthRefreshed: EventKey<AuthRefreshedPayload> = EventKey("auth:refreshed")

	/** Sign-in is ready for requests. */
	public val AuthReady: EventKey<Unit> = EventKey("authReady")

	private val authReadyErrorKey: EventKey<PlayerErrorEvent> = EventKey("authReadyError")

	@get:Deprecated("Setup has no separate failure at this stage. Handle the setup failure directly.")
	public val AuthReadyError: EventKey<PlayerErrorEvent> = authReadyErrorKey

	/** The player uses another engine now. */
	public val BackendChanged: EventKey<BackendChangedPayload> = EventKey("backend:changed")

	/** The engine failed. */
	public val BackendError: EventKey<BackendErrorPayload> = EventKey("backend:error")

	/** The engine loaded the source. */
	public val BackendLoaded: EventKey<BackendLoadedPayload> = EventKey("backend:loaded")

	/** The engine started to load a source. */
	public val BackendLoading: EventKey<BackendLoadingPayload> = EventKey("backend:loading")

	/** The speed of the engine changed. */
	public val BackendRateChange: EventKey<RateChange> = EventKey("backend:ratechange")

	/** The engine stopped getting data. */
	public val BackendStalled: EventKey<BackendStalledPayload> = EventKey("backend:stalled")

	/** The engine waits for data. */
	public val BackendWaiting: EventKey<Unit> = EventKey("backend:waiting")

	/** The list of played items changed. */
	public val Backlog: EventKey<QueueChange> = EventKey("backlog")

	/** Items were added to the list of played items. */
	public val BacklogAppend: EventKey<tv.nomercy.player.core.events.QueueAppend> = EventKey("backlog:append")

	/** The list of played items was emptied. */
	public val BacklogClear: EventKey<tv.nomercy.player.core.events.QueueClear> = EventKey("backlog:clear")

	/** Items were removed from the list of played items. */
	public val BacklogRemove: EventKey<tv.nomercy.player.core.events.QueueRemove> = EventKey("backlog:remove")

	/** Fires before `audioTrack(idx)` changes the active audio track. */
	public val BeforeAudioTrack: EventKey<BeforeEvent<BeforeAudioTrackPayload>> = EventKey("beforeAudioTrack")

	/**
	 * Fires before `dispose()` tears the player down. A listener may
	 * `preventDefault()` — e.g. a Connect plugin flushing final playback state
	 * to a remote session before allowing teardown. Prevented calls leave the
	 * player fully alive; `disposePrevented` fires instead of `dispose`.
	 */
	public val BeforeDispose: EventKey<BeforeEvent<Unit>> = EventKey("beforeDispose")

	/**
	 * Fires before `language(tag)` switches the active language and loads
	 * plugin translation bundles. A listener may `preventDefault()` to keep
	 * the current language, or mutate `data.lang` to redirect the switch.
	 */
	public val BeforeLanguage: EventKey<BeforeEvent<BeforeLanguagePayload>> = EventKey("beforeLanguage")

	/** An item is about to be loaded; a listener may prevent or delay it. */
	public val BeforeLoad: EventKey<BeforeEvent<BeforeLoadPayload>> = EventKey("beforeLoad")

	/** A method is about to change the player; a listener may prevent it. */
	public val BeforeMutation: EventKey<BeforeEvent<BeforeMutationPayload>> = EventKey("beforeMutation")

	/**
	 * Fires before `mute()` or `unmute()` changes the mute state. `data.muted`
	 * carries the target state (`true` for `mute()`, `false` for `unmute()`).
	 * No-ops (already in the target state) never dispatch.
	 */
	public val BeforeMute: EventKey<BeforeEvent<MuteChange>> = EventKey("beforeMute")

	/** The player is about to go to the next item; a listener may prevent or delay it. */
	public val BeforeNext: EventKey<BeforeEvent<ActionOptions>> = EventKey("beforeNext")

	/** Playback is about to pause; a listener may prevent or delay it. */
	public val BeforePause: EventKey<BeforeEvent<ActionOptions>> = EventKey("beforePause")

	/** Playback is about to start; a listener may prevent or delay it. */
	public val BeforePlay: EventKey<BeforeEvent<ActionOptions>> = EventKey("beforePlay")

	/**
	 * Fires before `playbackRate(rate)` applies a new rate. Fires
	 * unconditionally — independent of `setup({ mutationGuards })` — same
	 * rationale as `beforeVolume`. `data.rate` is already clamped to
	 * `[0.25, 2]`.
	 */
	public val BeforePlaybackRate: EventKey<BeforeEvent<RateChange>> = EventKey("beforePlaybackRate")

	/** The player is about to go to the previous item; a listener may prevent or delay it. */
	public val BeforePrevious: EventKey<BeforeEvent<ActionOptions>> = EventKey("beforePrevious")

	/** Fires before `repeatState(state)` changes the repeat mode. */
	public val BeforeRepeat: EventKey<BeforeEvent<RepeatChange>> = EventKey("beforeRepeat")

	/** The clamped destination in seconds. A listener may change the time or prevent the seek. */
	public val BeforeSeek: EventKey<BeforeEvent<SeekPosition>> = EventKey("beforeSeek")

	/** Setup is about to start; a listener may still prevent it. */
	public val BeforeSetup: EventKey<BeforeEvent<Unit>> = EventKey("beforeSetup")

	/**
	 * Fires before `shuffleState(state)` changes the shuffle mode. `data.state`
	 * is already normalised to `ShuffleState` — the boolean shorthand accepted
	 * by `shuffleState()` is resolved before this dispatches.
	 */
	public val BeforeShuffle: EventKey<BeforeEvent<ShuffleChange>> = EventKey("beforeShuffle")

	/** Playback is about to stop; a listener may prevent or delay it. */
	public val BeforeStop: EventKey<BeforeEvent<ActionOptions>> = EventKey("beforeStop")

	/**
	 * Fires before `subtitle(idx)` changes the active subtitle track.
	 * `data.track` mirrors the setter argument — `null` (or negative) disables
	 * subtitles.
	 */
	public val BeforeSubtitle: EventKey<BeforeEvent<BeforeSubtitlePayload>> = EventKey("beforeSubtitle")

	/**
	 * Fires before `transferTo(target)` hands playback off to a remote target
	 * (or pulls it back to local). The Connect-critical device-handoff hook —
	 * a plugin may `preventDefault()` to block a handoff (e.g. DRM-restricted
	 * content) or `delay()` while confirming the remote device is reachable.
	 * Named `beforeTransfer` (not `beforeCastState`) because `castState` is the
	 * state *notification*; `transferTo` is the action.
	 */
	public val BeforeTransfer: EventKey<BeforeEvent<BeforeTransferPayload>> = EventKey("beforeTransfer")

	/**
	 * Fires before `volume(level)` applies a new level. Fires unconditionally
	 * — independent of `setup({ mutationGuards })` — so a Connect plugin can
	 * reliably intercept volume changes without opting the player into the
	 * generic mutation-guard surface. Internal fade-in ramps (`load({ fadeIn })`)
	 * bypass this hook entirely; they are not user-facing volume commands.
	 */
	public val BeforeVolume: EventKey<BeforeEvent<VolumeChange>> = EventKey("beforeVolume")

	/** The state of playback on another device changed. */
	public val CastState: EventKey<CastStatePayload> = EventKey("castState")

	/** The player went to a chapter. */
	public val Chapter: EventKey<ChapterPayload> = EventKey("chapter")

	/** The chapter list of the item was read. */
	public val Chapters: EventKey<ChaptersPayload> = EventKey("chapters")

	/** The settings of the player are complete. */
	public val ConfigResolved: EventKey<ConfigResolvedPayload> = EventKey("configResolved")

	private val configResolvedErrorKey: EventKey<PlayerErrorEvent> = EventKey("configResolvedError")

	@get:Deprecated("Setup has no separate failure at this stage. Handle the setup failure directly.")
	public val ConfigResolvedError: EventKey<PlayerErrorEvent> = configResolvedErrorKey

	/** A timed line became active. */
	public val CueEnter: EventKey<CueEvent> = EventKey("cue:enter")

	/** A timed line stopped being active. */
	public val CueExit: EventKey<CueEvent> = EventKey("cue:exit")

	/** Active cues of the selected `descriptions` track; never drawn by the subtitle overlay. */
	public val DescriptionCue: EventKey<SubtitleCueChange> = EventKey("descriptionCue")

	/** The player is gone and takes no more commands. */
	public val Dispose: EventKey<Unit> = EventKey("dispose")

	/** A listener refused the dispose. */
	public val DisposePrevented: EventKey<PreventedAction> = EventKey("disposePrevented")

	/** The length of the item is known or changed, in seconds. */
	public val Duration: EventKey<Double> = EventKey("duration")

	/** The item played to its end. */
	public val Ended: EventKey<Unit> = EventKey("ended")

	/** An error that broke an action; the player goes on. */
	public val Error: EventKey<PlayerErrorEvent> = EventKey("error")

	/** An error that ends playback. */
	public val Fatal: EventKey<PlayerErrorEvent> = EventKey("fatal")

	/** A request has its answer. */
	public val FetchComplete: EventKey<FetchCompletePayload> = EventKey("fetch:complete")

	/** A request is tried again. */
	public val FetchRetry: EventKey<FetchRetryPayload> = EventKey("fetch:retry")

	/** Fetch lifecycle — observability for loading UI / telemetry. */
	public val FetchStart: EventKey<FetchStartPayload> = EventKey("fetch:start")

	/** The first picture or sound of the item is out. */
	public val FirstFrame: EventKey<Unit> = EventKey("firstFrame")

	/** A note that needs no action. */
	public val Info: EventKey<PlayerErrorEvent> = EventKey("info")

	/** An item was picked, or after setup a `queue()` changed the current one (in a microtask). */
	public val Item: EventKey<ItemChange> = EventKey("item")

	/**
	 * Fires once per item when `remaining <= itemEndingSoonThreshold` (default 10 s).
	 * `item` is the currently-playing item at the moment the threshold was crossed.
	 * The latch resets on each new item so the event fires exactly once per item.
	 */
	public val ItemEndingSoon: EventKey<tv.nomercy.player.core.events.ItemEndingSoon> = EventKey("itemEndingSoon")

	/** Fires once when an item fails to start: a codec, stream, URL, file or server failure. */
	public val ItemFailed: EventKey<tv.nomercy.player.core.events.ItemFailed> = EventKey("itemFailed")

	/** Fires from `next()` when an item's media is missing (HTTP 404 or 410) and the player moves on. */
	public val ItemSkipped: EventKey<tv.nomercy.player.core.events.ItemSkipped> = EventKey("itemSkipped")

	/** The language of the player changed. */
	public val Language: EventKey<LanguagePayload> = EventKey("language")

	/** A listener refused the change of language. */
	public val LanguagePrevented: EventKey<LanguagePreventedPayload> = EventKey("languagePrevented")

	/** The picture plays another level of the stream now. */
	public val LevelSwitched: EventKey<LevelSwitchedPayload> = EventKey("level-switched")

	/**
	 * Fires whenever the listener count for a named event changes. Useful for
	 * devtools that want to track which events are being observed.
	 */
	public val ListenersChanged: EventKey<ListenersChangedPayload> = EventKey("listeners-changed")

	/** A listener refused the load. */
	public val LoadPrevented: EventKey<LoadPreventedPayload> = EventKey("loadPrevented")

	/**
	 * The item is ready to play. It always comes before `playing`, also when play was asked while the
	 * item loaded.
	 */
	public val MediaReady: EventKey<Unit> = EventKey("mediaReady")

	private val mediaReadyErrorKey: EventKey<PlayerErrorEvent> = EventKey("mediaReadyError")

	@get:Deprecated("Setup has no separate failure at this stage. Handle the setup failure directly.")
	public val MediaReadyError: EventKey<PlayerErrorEvent> = mediaReadyErrorKey

	/** A listener refused a change to the player. */
	public val MutationPrevented: EventKey<MutationPreventedPayload> = EventKey("mutationPrevented")

	/** The sound was muted or unmuted. */
	public val Mute: EventKey<MuteChange> = EventKey("mute")

	/** A listener refused the mute change. */
	public val MutePrevented: EventKey<PreventedAction> = EventKey("mutePrevented")

	/** The network is gone. */
	public val NetworkOffline: EventKey<Unit> = EventKey("network:offline")

	/** The network is back. */
	public val NetworkOnline: EventKey<Unit> = EventKey("network:online")

	/**
	 * Fires when a network transition reveals a slow connection: online but
	 * downlink < 1.5 Mbps. `rttMs` is `undefined` when the Network Information
	 * API is unavailable (Firefox, Safari). Only fires when the condition
	 * transitions from not-slow to slow — not on every heartbeat.
	 */
	public val NetworkSlow: EventKey<NetworkSlowPayload> = EventKey("network:slow")

	/** The player went to the next item. */
	public val Next: EventKey<PlaySource> = EventKey("next")

	/** A listener refused the step to the next item. */
	public val NextPrevented: EventKey<PreventedAction> = EventKey("nextPrevented")

	/** Playback was paused. */
	public val Pause: EventKey<PlaySource> = EventKey("pause")

	/** A listener refused the pause. */
	public val PausePrevented: EventKey<PreventedAction> = EventKey("pausePrevented")

	/** The player moved from one phase to another. */
	public val Phase: EventKey<PhaseChange> = EventKey("phase")

	/** Playback was started. */
	public val Play: EventKey<PlaySource> = EventKey("play")

	/** The figures about how playback goes. */
	public val PlaybackMetrics: EventKey<PlaybackMetrics> = EventKey("playback:metrics")

	/** The playback speed changed. */
	public val PlaybackRate: EventKey<RateChange> = EventKey("playbackRate")

	/** A listener refused the change of speed. */
	public val PlaybackRatePrevented: EventKey<PreventedAction> = EventKey("playbackRatePrevented")

	/**
	 * Fires when the backend confirms media is actively rendering — equivalent
	 * to the HTML `playing` event (fires after buffering resolves, not just on
	 * `play()` call). Emitted by per-library backend wiring, not by kit transport.
	 * Carries no payload — the signal itself is the notification.
	 */
	public val Playing: EventKey<Unit> = EventKey("playing")

	/** The playlist could not be fetched or read. */
	public val PlaylistError: EventKey<PlaylistErrorPayload> = EventKey("playlistError")

	/** The playlist is in the queue. */
	public val PlaylistReady: EventKey<PlaylistReadyPayload> = EventKey("playlistReady")

	/** The playlist stage of setup failed. */
	public val PlaylistResolveError: EventKey<PlayerErrorEvent> = EventKey("playlistResolveError")

	/** The playlist is being fetched from this address. */
	public val PlaylistResolving: EventKey<PlaylistResolvingPayload> = EventKey("playlistResolving")

	/** While true the opening title will play, so the available action is pause. */
	public val PlayPending: EventKey<Boolean> = EventKey("playPending")

	/** A listener refused the start of playback. */
	public val PlayPrevented: EventKey<PreventedAction> = EventKey("playPrevented")

	/** A plugin was turned off. */
	public val PluginDisabled: EventKey<PluginDisabledPayload> = EventKey("plugin:disabled")

	/** A plugin was removed. */
	public val PluginDisposed: EventKey<PluginDisposedPayload> = EventKey("plugin:disposed")

	/** A plugin was turned on. */
	public val PluginEnabled: EventKey<PluginEnabledPayload> = EventKey("plugin:enabled")

	/** A plugin raised an error. */
	public val PluginError: EventKey<PlayerErrorEvent> = EventKey("plugin:error")

	/** A plugin could not be installed. */
	public val PluginFailed: EventKey<PluginFailedPayload> = EventKey("plugin:failed")

	/** A plugin was installed. */
	public val PluginInstalled: EventKey<PluginInstalledPayload> = EventKey("plugin:installed")

	/** The options of a plugin changed. */
	public val PluginOptsChanged: EventKey<PluginOptsChangedPayload> = EventKey("plugin:opts:changed")

	/** A plugin raised a warning. */
	public val PluginWarning: EventKey<PlayerErrorEvent> = EventKey("plugin:warning")

	/** All plugins are registered. */
	public val PluginsRegistered: EventKey<Unit> = EventKey("pluginsRegistered")

	private val pluginsRegisteredErrorKey: EventKey<PlayerErrorEvent> = EventKey("pluginsRegisteredError")

	@get:Deprecated("Setup has no separate failure at this stage. Handle the setup failure directly.")
	public val PluginsRegisteredError: EventKey<PlayerErrorEvent> = pluginsRegisteredErrorKey

	/** The plugins are about to be registered. */
	public val PluginsRegistering: EventKey<Unit> = EventKey("pluginsRegistering")

	private val pluginsRegisteringErrorKey: EventKey<PlayerErrorEvent> = EventKey("pluginsRegisteringError")

	@get:Deprecated("Setup has no separate failure at this stage. Handle the setup failure directly.")
	public val PluginsRegisteringError: EventKey<PlayerErrorEvent> = pluginsRegisteringErrorKey

	/** All queued preload assets have been fetched successfully. */
	public val PreloadComplete: EventKey<PreloadCompletePayload> = EventKey("preloadComplete")

	/** One or more preload assets could not be fetched (non-fatal). */
	public val PreloadError: EventKey<PreloadErrorPayload> = EventKey("preloadError")

	/** An individual preload asset completed or failed — progress update. */
	public val PreloadProgress: EventKey<PreloadProgressPayload> = EventKey("preloadProgress")

	/** The player began prefetching assets for the next item. */
	public val PreloadStart: EventKey<PreloadStartPayload> = EventKey("preloadStart")

	/** The player went to the previous item. */
	public val Previous: EventKey<PlaySource> = EventKey("previous")

	/** A listener refused the step to the previous item. */
	public val PreviousPrevented: EventKey<PreventedAction> = EventKey("previousPrevented")

	/**
	 * Throttled time update — fires at most every `progressIntervalMs`
	 * (default 5000 ms). Use this instead of `time` for server-side
	 * watch-position saves and analytics to avoid per-frame callback noise.
	 */
	public val Progress: EventKey<ProgressPayload> = EventKey("progress")

	/** Quality went to automatic or to a choice of the viewer. */
	public val QualityState: EventKey<QualityStatePayload> = EventKey("qualityState")

	/** The queue changed. */
	public val Queue: EventKey<QueueChange> = EventKey("queue")

	/** Items were added at the end of the queue. */
	public val QueueAppend: EventKey<tv.nomercy.player.core.events.QueueAppend> = EventKey("queue:append")

	/** The queue was emptied. */
	public val QueueClear: EventKey<tv.nomercy.player.core.events.QueueClear> = EventKey("queue:clear")

	/**
	 * Fires from `next()` when there is nothing to move to: the end of a
	 * non-repeating queue, or an empty queue under any repeat mode. An item
	 * ending on its own reaches it only with auto advance: video's
	 * `autoAdvance` (on by default) or music's `AutoAdvancePlugin`.
	 */
	public val QueueExhausted: EventKey<Unit> = EventKey("queue:exhausted")

	/** Items were added inside the queue. */
	public val QueueInsert: EventKey<tv.nomercy.player.core.events.QueueInsert> = EventKey("queue:insert")

	/** An item moved to another place in the queue. */
	public val QueueMove: EventKey<tv.nomercy.player.core.events.QueueMove> = EventKey("queue:move")

	/** The queue changed, silent calls included; for parts that keep state from the queue. */
	public val QueueMutated: EventKey<Unit> = EventKey("queue:mutated")

	/** Items were added at the start of the queue. */
	public val QueuePrepend: EventKey<tv.nomercy.player.core.events.QueuePrepend> = EventKey("queue:prepend")

	/** Items were removed from the queue. */
	public val QueueRemove: EventKey<tv.nomercy.player.core.events.QueueRemove> = EventKey("queue:remove")

	/** The queue was put in a random order. */
	public val QueueShuffle: EventKey<QueueChange> = EventKey("queue:shuffle")

	/** The queue was sorted. */
	public val QueueSort: EventKey<QueueChange> = EventKey("queue:sort")

	/** Setup is complete and the player takes commands. */
	public val Ready: EventKey<Unit> = EventKey("ready")

	/** The repeat mode changed. */
	public val Repeat: EventKey<RepeatChange> = EventKey("repeat")

	/** A listener refused the change of repeat mode. */
	public val RepeatPrevented: EventKey<PreventedAction> = EventKey("repeatPrevented")

	/** A seek was asked for this time. */
	public val Seek: EventKey<SeekPosition> = EventKey("seek")

	/**
	 * Fires after a seek settles — once the backend has repositioned and
	 * confirmed the new position. `seek` fires at dispatch time (before the
	 * backend moves); `seeked` fires after.
	 */
	public val Seeked: EventKey<SeekPosition> = EventKey("seeked")

	/** A listener refused the seek. */
	public val SeekPrevented: EventKey<PreventedAction> = EventKey("seekPrevented")

	/** Only a changed step emits its value. Setup, repeats and invalid writes are silent. */
	public val SeekStep: EventKey<SeekStepChange> = EventKey("seekStep")

	/** Setup started for this container. */
	public val SetupStart: EventKey<SetupStartPayload> = EventKey("setupStart")

	private val setupStartErrorKey: EventKey<PlayerErrorEvent> = EventKey("setupStartError")

	@get:Deprecated("Setup has no separate failure at this stage. Handle the setup failure directly.")
	public val SetupStartError: EventKey<PlayerErrorEvent> = setupStartErrorKey

	/** Shuffle was turned on or off. */
	public val Shuffle: EventKey<ShuffleChange> = EventKey("shuffle")

	/** A listener refused the shuffle change. */
	public val ShufflePrevented: EventKey<PreventedAction> = EventKey("shufflePrevented")

	/** This source plays now; without an offer it is a level of the playlist, by its index. */
	public val SourceChosen: EventKey<SourceChosen> = SourceEvents.Chosen

	/** This source gives no picture on this device. */
	public val SourceRefused: EventKey<SourceRefused> = SourceEvents.Refused

	/** The player went to another source by itself. A level the viewer picked is not in here. */
	public val SourceSwitched: EventKey<SourceSwitched> = SourceEvents.Switched

	/** Playback was stopped. */
	public val Stop: EventKey<PlaySource> = EventKey("stop")

	/** A listener refused the stop. */
	public val StopPrevented: EventKey<PreventedAction> = EventKey("stopPrevented")

	private val streamEncryptedKey: EventKey<StreamEncryptedPayload> = EventKey("stream:encrypted")

	@get:Deprecated("Native engines handle encryption without exposing initialization data.")
	public val StreamEncrypted: EventKey<StreamEncryptedPayload> = streamEncryptedKey

	/** The stream reader failed. */
	public val StreamError: EventKey<StreamError> = EventKey("stream:error")

	/** One piece of the stream was fetched. */
	public val StreamFragmentLoaded: EventKey<StreamFragmentLoadedPayload> = EventKey("stream:fragment-loaded")

	/** The stream reader weighed a level. */
	public val StreamLevelConsidered: EventKey<StreamLevelConsideredPayload> = EventKey("stream:level-considered")

	/** The stream reader went to another level. */
	public val StreamLevelSwitched: EventKey<StreamLevelSwitchedPayload> = EventKey("stream:level-switched")

	/** The list of levels and tracks of the stream was read. */
	public val StreamManifestLoaded: EventKey<StreamManifestLoadedPayload> = EventKey("stream:manifest-loaded")

	/** The stream readers are ready. */
	public val StreamsReady: EventKey<Unit> = EventKey("streamsReady")

	private val streamsReadyErrorKey: EventKey<PlayerErrorEvent> = EventKey("streamsReadyError")

	@get:Deprecated("Setup has no separate failure at this stage. Handle the setup failure directly.")
	public val StreamsReadyError: EventKey<PlayerErrorEvent> = streamsReadyErrorKey

	/** `itemChange` is set when a new item started, so nobody picked this track. */
	public val Subtitle: EventKey<SubtitlePayload> = EventKey("subtitle")

	/** The active subtitle lines changed. A change of item sends one with no lines. */
	public val SubtitleCue: EventKey<SubtitleCueChange> = EventKey("subtitleCue")

	/** A listener refused the change of subtitle track. */
	public val SubtitlePrevented: EventKey<SubtitlePreventedPayload> = EventKey("subtitlePrevented")

	/**
	 * Fires when `addSubtitleTrack()` or `removeSubtitleTrack()` changes the
	 * sidecar subtitle set on the active item. Carries the full merged list
	 * (backend + sidecar, same shape as `subtitles()`) so a subscribed menu
	 * redraws without a separate `subtitles()` call.
	 */
	public val Subtitles: EventKey<SubtitlesPayload> = EventKey("subtitles")

	/** The look of the subtitles changed. */
	public val SubtitleStyle: EventKey<SubtitleStyle> = EventKey("subtitleStyle")

	/**
	 * Per-tick playback clock. The payload is the full `TimeState` snapshot —
	 * `time`/`position`, `duration`, `buffered`, `remaining`, `percentage` —
	 * the same shape `timeData()` returns, so listeners never re-derive time
	 * math from getters inside the handler.
	 */
	public val Time: EventKey<TimeUpdate> = EventKey("time")

	/** A listener refused the hand-over to another device. */
	public val TransferPrevented: EventKey<TransferPreventedPayload> = EventKey("transferPrevented")

	/** The transition was aborted before it could complete. */
	public val TransitionCancelled: EventKey<TransitionCancelledPayload> = EventKey("transitionCancelled")

	/** The transition completed — incoming is now primary. */
	public val TransitionComplete: EventKey<TransitionCompletePayload> = EventKey("transitionComplete")

	/**
	 * Per-frame progress during the transition window.
	 * `fraction` is [0..1] — 0 at transition start, 1 at completion.
	 */
	public val TransitionProgress: EventKey<TransitionProgressPayload> = EventKey("transitionProgress")

	/** The transition window has begun (outgoing fading, incoming starting). */
	public val TransitionStart: EventKey<TransitionStartPayload> = EventKey("transitionStart")

	/** The player cannot be seen any more. */
	public val VisibilityHidden: EventKey<Unit> = EventKey("visibility:hidden")

	/** The player can be seen again. */
	public val VisibilityVisible: EventKey<Unit> = EventKey("visibility:visible")

	/** The volume changed. */
	public val Volume: EventKey<VolumeChange> = EventKey("volume")

	/** A listener refused the change of volume. */
	public val VolumePrevented: EventKey<PreventedAction> = EventKey("volumePrevented")

	/** Something went wrong and playback is not broken. */
	public val Warning: EventKey<PlayerErrorEvent> = EventKey("warning")

	/** Every key of this object. */
	public val all: List<EventKey<*>> =
		listOf(
			Activity,
			AudioOutputChanged,
			AudioOutputsChanged,
			AudioTrack,
			AudioTrackPrevented,
			AudioTrackState,
			AuthFailed,
			AuthRefreshed,
			AuthReady,
			authReadyErrorKey,
			BackendChanged,
			BackendError,
			BackendLoaded,
			BackendLoading,
			BackendRateChange,
			BackendStalled,
			BackendWaiting,
			Backlog,
			BacklogAppend,
			BacklogClear,
			BacklogRemove,
			BeforeAudioTrack,
			BeforeDispose,
			BeforeLanguage,
			BeforeLoad,
			BeforeMutation,
			BeforeMute,
			BeforeNext,
			BeforePause,
			BeforePlay,
			BeforePlaybackRate,
			BeforePrevious,
			BeforeRepeat,
			BeforeSeek,
			BeforeSetup,
			BeforeShuffle,
			BeforeStop,
			BeforeSubtitle,
			BeforeTransfer,
			BeforeVolume,
			CastState,
			Chapter,
			Chapters,
			ConfigResolved,
			configResolvedErrorKey,
			CueEnter,
			CueExit,
			DescriptionCue,
			Dispose,
			DisposePrevented,
			Duration,
			Ended,
			Error,
			Fatal,
			FetchComplete,
			FetchRetry,
			FetchStart,
			FirstFrame,
			Info,
			Item,
			ItemEndingSoon,
			ItemFailed,
			ItemSkipped,
			Language,
			LanguagePrevented,
			LevelSwitched,
			ListenersChanged,
			LoadPrevented,
			MediaReady,
			mediaReadyErrorKey,
			MutationPrevented,
			Mute,
			MutePrevented,
			NetworkOffline,
			NetworkOnline,
			NetworkSlow,
			Next,
			NextPrevented,
			Pause,
			PausePrevented,
			Phase,
			Play,
			PlaybackMetrics,
			PlaybackRate,
			PlaybackRatePrevented,
			Playing,
			PlaylistError,
			PlaylistReady,
			PlaylistResolveError,
			PlaylistResolving,
			PlayPending,
			PlayPrevented,
			PluginDisabled,
			PluginDisposed,
			PluginEnabled,
			PluginError,
			PluginFailed,
			PluginInstalled,
			PluginOptsChanged,
			PluginWarning,
			PluginsRegistered,
			pluginsRegisteredErrorKey,
			PluginsRegistering,
			pluginsRegisteringErrorKey,
			PreloadComplete,
			PreloadError,
			PreloadProgress,
			PreloadStart,
			Previous,
			PreviousPrevented,
			Progress,
			QualityState,
			Queue,
			QueueAppend,
			QueueClear,
			QueueExhausted,
			QueueInsert,
			QueueMove,
			QueueMutated,
			QueuePrepend,
			QueueRemove,
			QueueShuffle,
			QueueSort,
			Ready,
			Repeat,
			RepeatPrevented,
			Seek,
			Seeked,
			SeekPrevented,
			SeekStep,
			SetupStart,
			setupStartErrorKey,
			Shuffle,
			ShufflePrevented,
			SourceChosen,
			SourceRefused,
			SourceSwitched,
			Stop,
			StopPrevented,
			streamEncryptedKey,
			StreamError,
			StreamFragmentLoaded,
			StreamLevelConsidered,
			StreamLevelSwitched,
			StreamManifestLoaded,
			StreamsReady,
			streamsReadyErrorKey,
			Subtitle,
			SubtitleCue,
			SubtitlePrevented,
			Subtitles,
			SubtitleStyle,
			Time,
			TransferPrevented,
			TransitionCancelled,
			TransitionComplete,
			TransitionProgress,
			TransitionStart,
			VisibilityHidden,
			VisibilityVisible,
			Volume,
			VolumePrevented,
			Warning,
		)
}
