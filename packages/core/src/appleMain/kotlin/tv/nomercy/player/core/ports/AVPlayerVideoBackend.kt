// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVErrorDecodeFailed
import platform.AVFoundation.AVFoundationErrorDomain
import platform.AVFoundation.AVKeyValueStatusLoaded
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVMutableAudioMix
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerAudiovisualBackgroundPlaybackPolicyContinuesIfPossible
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerTimeControlStatusPaused
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.addPeriodicTimeObserverForInterval
import platform.AVFoundation.asset
import platform.AVFoundation.audioMix
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.loadValuesAsynchronouslyForKeys
import platform.AVFoundation.loadedTimeRanges
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.playable
import platform.AVFoundation.rate
import platform.AVFoundation.removeTimeObserver
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.seekableTimeRanges
import platform.AVFoundation.setAudiovisualBackgroundPlaybackPolicy
import platform.AVFoundation.setAutomaticallyPreservesTimeOffsetFromLive
import platform.AVFoundation.setConfiguredTimeOffsetFromLive
import platform.AVFoundation.setPreferredForwardBufferDuration
import platform.AVFoundation.timeControlStatus
import platform.AVFoundation.tracksWithMediaType
import platform.AVFoundation.volume
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSError
import platform.Foundation.NSURL
import platform.UIKit.UIDevice
import platform.UIKit.UIUserInterfaceIdiomTV
import tv.nomercy.player.core.device.AppleError
import tv.nomercy.player.core.device.AppleWatching
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.addressFailure
import tv.nomercy.player.core.device.hdrFailure
import tv.nomercy.player.core.events.SubtitleCue
import tv.nomercy.player.core.events.SubtitleCueChange
import tv.nomercy.player.core.media.QualityDescriptor
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource

private const val TIME_OBSERVER_HZ = 4.0
private const val NANOS_PER_SECOND = 1_000_000_000
private const val MILLIS_PER_SECOND = 1000.0
private const val PLAYABLE_KEY = "playable"

// duration and tracks as well: without them the item reports an indefinite
// duration and a scrubber has nothing to draw.
private val LOADED_KEYS = listOf(PLAYABLE_KEY, "duration", "tracks", SELECTION_KEY)

// Spelled out rather than imported. The constant is declared in AVAsset.h and
// Kotlin/Native does not surface it, so the string is the binding.
private const val HTTP_HEADER_FIELDS_KEY = "AVURLAssetHTTPHeaderFieldsKey"

// The Apple engine, over AVFoundation.
//
// AVPlayer is the only decoder on iOS and tvOS that gets hardware decode,
// background audio and AirPlay without fighting the platform, so the job here is
// not choosing an engine but translating one: AVPlayer's status properties into
// the canonical event vocabulary every controller above is written against.
//
// AVFoundation reports through KVO and notifications rather than a listener
// interface, and its numbers are CMTime rather than seconds. Both conversions
// happen here, once.
@OptIn(ExperimentalForeignApi::class)
@Suppress("TooManyFunctions")
public class AVPlayerVideoBackend : VideoBackend {
	private val bus = StringEventBus()

	// Public because video has to be drawn somewhere and only the caller knows
	// where. AVPlayerLayer is handed the player itself, so a backend that kept
	// this private could decode a film and show no one. Nothing above the UI
	// layer touches it: every playback call goes through MediaBackend, and this
	// is the render target alone.
	public val avPlayer: AVPlayer = AVPlayer().also(::playOnUnseen)

	private val player: AVPlayer = avPlayer

	override val deviceHost: DeviceHost get() = appleDeviceHost

	override val reportsPlayingBeforeOutput: Boolean = true

	// AVPlayer reports position through a periodic observer rather than a
	// property change, at whatever rate is asked for. Four times a second is
	// what a scrubber can show; asking for sixty would wake the CPU for nothing.
	private var timeObserver: Any? = null

	// A live stream that played to its end keeps an indefinite duration.
	@Volatile private var endedItem: AVPlayerItem? = null

	private val watching = AppleWatching(emit = bus::emit, pause = { avPlayer.pause() })
	private val watchingStarted = TimeSource.Monotonic.markNow()
	private val seenPicture = AVSeenPicture()
	private val signs = AppleSigns()
	private val rendition = AVPlayerQuality(player, PlayingLevel(bus))
	internal var audioOnly: Boolean = false

	private val silentChecks = AppleSilentChecks(watching::failed, signs::live)
	internal var playlistReader: suspend (String, Map<String, String>) -> String? = ::readApplePlaylist

	// The periodic observer is silent while playback stalls, so this is read when asked.
	override val isLineAway: Boolean
		get() =
			player.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate &&
				signs.isLineAway(appleLog(player.currentItem))

	private val observers =
		AppleItemObservers(::activeItem, ::ended, ::reportFailure, ::itemSignal, watching::mediaServicesReset)

	private var announcedCanPlay: Boolean = false
	private var lastSubtitleTracks: List<SubtitleTrack> = emptyList()

	// Mirrors of what the engine last reported. AVFoundation is main-thread
	// affine like every other Apple UI object, and the contract above is
	// synchronous and callable from anywhere.
	private var cachedTime: Double = 0.0
	private val seeks = LatestSeek()
	private var cachedDuration: Double by bus.lengthCache()
	private var cachedLive: Boolean = false
	private var cachedVolume: Float = 1.0f
	private var cachedRate: Double = 1.0
	private var cachedState: BackendState = BackendState.IDLE

	init {
		timeObserver =
			player.addPeriodicTimeObserverForInterval(
				interval = CMTimeMakeWithSeconds(1.0 / TIME_OBSERVER_HZ, NANOS_PER_SECOND),
				queue = observers.queue,
			) { _ ->
				refreshCache()
				reportStatusChanges()
				val look = seenPicture.seen(player.look(cachedTime), player)
				watching.take(look, watchingStarted.elapsedNow().inWholeMilliseconds)
				if (seeks.current == null) bus.emit(CanonicalBackendEvent.TIME_UPDATE, cachedTime)
			}
	}

	private fun itemSignal(
		item: AVPlayerItem,
		stalled: Boolean,
	) {
		if (watching.hasFailed || item == endedItem) return
		if (item.status == AVPlayerItemStatusFailed) return reportFailure(item, item.error)
		refreshCache()
		reportSigns(item)
		if (stalled && isPlayWanted) reportWaiting()
	}

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		if (isReleased) return
		seeks.clear()
		bus.emit(CanonicalBackendEvent.LOAD_START, url)
		announcedCanPlay = false
		lastSubtitleTracks = emptyList()
		refusedAsUnplayable = false
		watching.newItem()
		endedItem = null
		cachedState = BackendState.IDLE
		signs.restart(opts.sourceNow.isMadeNow)
		rendition.playingLevel.restart()
		cachedDuration = 0.0
		decodeRestart.forget()
		// The previous item's last line, taken off the picture before the next
		// one's first frame arrives. The web backend does this in unload().
		announceCues(emptyList())

		val asset: AVURLAsset? = assetFor(url, opts.headers)
		requestedAsset = asset
		if (asset == null) {
			bus.emit(CanonicalBackendEvent.ERROR, addressFailure())
			return
		}

		// A seek before the player holds the item is silently dropped.
		pendingStartMs = opts.startPositionMs.coerceAtLeast(0L)
		pendingAudioLanguage = opts.preferredAudioLanguage
		val address = NSURL.URLWithString(url)
		if (address?.fileURL == false) reportWaiting()
		val playable = address?.let { silentChecks.newSource(it, opts, playlistReader) }
		if (asset !== requestedAsset) return
		if (playable == false) {
			stop()
			watching.failed(emptyPlaylistFailure())
		} else {
			assetLoader(asset) { onAssetLoaded(asset) }
			refreshCache()
		}
	}

	// What the viewer asked for last: a failed item stops the player by itself.
	private var isPlayWanted: Boolean = false

	override suspend fun play() {
		resume()
	}

	private fun resume() {
		if (isReleased) return
		isPlayWanted = true
		bus.emit(CanonicalBackendEvent.PLAY)
		player.play()
		refreshCache()
	}

	private val decodeRestart = DecodeRestart()

	// On a live stream a decode error is one broken picture, so playback goes on.
	internal fun restartAfterDecodeError(error: AppleError): Boolean {
		val isDecodeError: Boolean = error.domain == AVFoundationErrorDomain && error.code == AVErrorDecodeFailed
		val asset: AVURLAsset = requestedAsset?.takeIf { isDecodeError && isLive() } ?: return false
		val liveEdge: () -> Double? = { seekableRanges().lastOrNull()?.end }
		val startAt: Double = decodeRestart.startAt(cachedTime, liveEdge) ?: return false

		signs.restartedAfterDamage(cachedTime, error)
		pendingStartMs = (startAt * MILLIS_PER_SECOND).toLong()
		onAssetLoaded(asset)
		if (isPlayWanted) resume()
		return true
	}

	override fun pause() {
		isPlayWanted = false
		player.pause()
		refreshCache()
		bus.emit(CanonicalBackendEvent.PAUSE)
	}

	override fun stop() {
		seeks.clear()
		requestedAsset = null
		isPlayWanted = false
		player.pause()
		player.replaceCurrentItemWithPlayerItem(null)
		refreshCache()
	}

	override fun currentTime(): Double = seeks.target ?: cachedTime

	override fun currentTime(seconds: Double) {
		signs.sought()
		val request = seeks.begin(seconds)
		player.seekToTime(CMTimeMakeWithSeconds(seconds, NANOS_PER_SECOND)) { finished ->
			if (seeks.current === request) {
				refreshCache()
				if (seeks.finish(request) && finished) bus.emit(CanonicalBackendEvent.TIME_UPDATE, cachedTime)
			}
		}
	}

	override fun duration(): Double = cachedDuration

	override fun volume(): Float = cachedVolume

	override fun volume(value: Float) {
		player.volume = value
		cachedVolume = value
	}

	override fun mute() {
		player.muted = true
	}

	override fun unmute() {
		player.muted = false
	}

	// buffered() is deliberately NOT overridden here. This engine reports
	// ranges, so MediaBackend's default walks them from the playhead and gets
	// the answer the web player gives.
	//
	// It was overridden, with the furthest end out of every range. That reads
	// the same as the walk right up to the case the walk exists for: a seek back
	// an hour leaves [0, 90] and [3500, 3600] with the playhead at 5, and the
	// furthest end says the buffer reaches 3600 over a stretch holding none.

	// AVFoundation is the one engine that reports both of these directly, so
	// these are the real thing rather than a frontier restated as a range.
	// Media3 and libVLC report a single number and the player fills in the rest.
	override fun bufferedRanges(): List<TimeRange> = rangesOf(player.currentItem?.loadedTimeRanges)

	override fun seekableRanges(): List<TimeRange> = rangesOf(player.currentItem?.seekableTimeRanges)

	override fun playbackRate(): Double = cachedRate

	override fun playbackRate(rate: Double) {
		player.rate = rate.toFloat()
		cachedRate = rate
	}

	override fun state(): BackendState = cachedState

	override fun on(
		event: String,
		fn: (Any?) -> Unit,
	): Unit = bus.on(event, fn)

	override fun off(
		event: String,
		fn: (Any?) -> Unit,
	): Unit = bus.off(event, fn)

	override fun release() {
		if (isReleased) return
		isReleased = true
		requestedAsset = null
		timeObserver?.let { player.removeTimeObserver(it) }
		timeObserver = null
		observers.release()
		legible.detach()
		seenPicture.release()
		silentChecks.release()
		player.replaceCurrentItemWithPlayerItem(null)
		externalPlayback.dispose()
	}

	// Built once, over the same AVPlayer this backend already owns — AirPlay is
	// the OS routing that player's own output, not a second engine. Lazy so a
	// backend that is released before anything ever asked for a route never
	// pays for the observer the real implementation installs.
	//
	// Per-target rather than a straight construction: the real route sender is
	// iOS-only (tvOS has no AVRoutePickerView — AirPlay there lives in Control
	// Center, outside any app's reach), and this class is compiled once for
	// every Apple target from the shared appleMain source set.
	private val externalPlayback: ExternalPlayback by lazy { makeExternalPlayback(player) }

	override fun externalPlayback(): ExternalPlayback = externalPlayback

	// AVFoundation reports the current rendition and accepts a ceiling for adaptation.
	override fun qualityLevels(): List<QualityLevel> = listOfNotNull(quality())

	override fun quality(): QualityLevel? = player.currentRendition()

	override fun startBitrateLimit(bitsPerSecond: Int): Unit = rendition.startBitrateLimit(bitsPerSecond)

	override fun quality(level: QualityLevel?): Unit = rendition.select(level)

	public var playableLadder: Collection<QualityDescriptor> by rendition::ladder

	override fun videoSize(): VideoSize? = player.renditionSize()

	private val tracks = AVPlayerTracks(player) { announceCues(emptyList()) }

	override fun audioTracks(): List<AudioTrack> = tracks.audioTracks()

	override fun audioTrack(): AudioTrack? = tracks.audioTrack()

	override fun audioTrack(track: AudioTrack): Unit = tracks.audioTrack(track)

	override fun subtitleTracks(): List<SubtitleTrack> = tracks.subtitleTracks()

	override fun subtitleTrack(): SubtitleTrack? = tracks.subtitleTrack()

	override fun subtitleTrack(track: SubtitleTrack?): Unit = tracks.subtitleTrack(track)

	// The cue channel, written in one place so the language cannot be attached
	// at one emit site and forgotten at another.
	private fun announceCues(cues: List<SubtitleCue>) {
		bus.emit(
			CanonicalBackendEvent.SUBTITLE_CUE,
			SubtitleCueChange(cues = cues, language = subtitleTrack()?.language),
		)
	}

	private val legible = AVLegibleCues(::announceCues)

	// The asset of the latest load(); a slower earlier one must not reach the player.
	@Volatile private var requestedAsset: AVURLAsset? = null

	@Volatile private var isReleased: Boolean = false

	// Test seam: lets a test finish one asset's key load after another's.
	internal var assetLoader: (AVURLAsset, () -> Unit) -> Unit = { asset, done ->
		asset.loadValuesAsynchronouslyForKeys(LOADED_KEYS) { done() }
	}

	/** Where the pending load should begin, applied once its item is in the player. */
	@Volatile private var pendingStartMs: Long = 0L

	@Volatile private var pendingAudioLanguage: String? = null

	// Set by the audio backend; a tap lives on one item's mix, so every new item needs its own.
	internal var audioMixSource: ((AVAssetTrack) -> AVMutableAudioMix?)? = null

	private fun attachAudioMix(
		item: AVPlayerItem,
		asset: AVURLAsset,
	) {
		val source: (AVAssetTrack) -> AVMutableAudioMix? = audioMixSource ?: return
		val track: AVAssetTrack = asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack ?: return
		item.audioMix = source(track)
	}

	private fun onAssetLoaded(asset: AVURLAsset) {
		if (asset !== requestedAsset) return
		val (status: Long, error: NSError?) = loadStateOf(asset, PLAYABLE_KEY)
		if (status != AVKeyValueStatusLoaded || !asset.playable) {
			silentChecks.failed(appleError(error, audioOnly = audioOnly).withTrackEvidence(asset))
			return
		}
		tracks.loadedAsset = asset
		val item = AVPlayerItem(asset = asset)
		pendingAudioLanguage?.let { language -> tracks.selectFirstAudio(item, language) }
		followFromLiveEdge(item, liveSync)
		attachAudioMix(item, asset)
		// Before the player is given the item, so the first cue of a film that
		// opens on dialogue is not missed while the output is being attached.
		legible.attach(item)
		rendition.attach(item, adaptive = !audioOnly && asset.URL.path?.endsWith(".m3u8", ignoreCase = true) == true)
		if (pendingStartMs > 0L) {
			player.seekToTime(CMTimeMakeWithSeconds(pendingStartMs / MILLIS_PER_SECOND, NANOS_PER_SECOND))
			pendingStartMs = 0L
		}
		refreshCache()
		announceReadyOnce()
		if (isPlayWanted) reportTimeControlChanges()
	}

	// AVFoundation has no "can play" callback: the item's status becomes
	// ReadyToPlay and whoever is watching notices. The periodic observer is
	// already running, so it is what notices.
	private fun reportStatusChanges() {
		val item = activeItem(player.currentItem) ?: return
		when (item.status) {
			AVPlayerItemStatusReadyToPlay -> {
				announceReadyOnce()
				reportSigns(item)
				if (player.timeControlStatus == AVPlayerTimeControlStatusPlaying) rendition.playing(item)
			}
			AVPlayerItemStatusFailed -> reportFailure(item, item.error)
			else -> Unit
		}
		reportSubtitleTrackChanges()
		reportTimeControlChanges()
	}

	private fun activeItem(candidate: Any?): AVPlayerItem? =
		player.currentItem?.takeIf { it == candidate && it.asset == requestedAsset }

	private fun reportFailure(
		item: AVPlayerItem,
		cause: NSError?,
	) {
		val error = appleError(cause, item, audioOnly).withTrackEvidence(item.asset)
		if (!restartAfterDecodeError(error)) silentChecks.failed(error)
	}

	private fun reportSigns(item: AVPlayerItem) {
		readSigns(appleLog(item), cachedTime)
	}

	internal fun readSigns(
		log: List<AppleLogEntry>,
		position: Double,
	) {
		val lost = signs.lostSince(log, bufferedRanges().lastOrNull()?.end ?: 0.0)
		repeat(lost) { bus.emit(CanonicalBackendEvent.SOURCE_PIECE_LOST, SkippedPiece(false, position)) }
		signs.damage(log, position, audioOnly)?.let { bus.emit(CanonicalBackendEvent.SOURCE_DAMAGED, it) }
	}

	private fun ended(item: AVPlayerItem) {
		if (watching.hasFailed) return
		refreshCache()
		reportSigns(item)
		endedItem = item
		followLive()
		cachedState = BackendState.READY
		finishTitle(cachedTime)
	}

	internal fun finishTitle(position: Double) {
		if (signs.missingEnd(position, cachedDuration)) {
			watching.failed(missingEndFailure())
		} else {
			bus.emit(CanonicalBackendEvent.ENDED)
		}
	}

	// The legible group answers empty until its key loads, so the list is
	// compared on each tick and announced only when it differs.
	private fun reportSubtitleTrackChanges() {
		val tracks: List<SubtitleTrack> = subtitleTracks()
		if (tracks == lastSubtitleTracks) return
		lastSubtitleTracks = tracks
		bus.emit(CanonicalBackendEvent.SUBTITLE_TRACKS)
	}

	private fun announceReadyOnce() {
		if (announcedCanPlay) return
		announcedCanPlay = true
		if (cachedState == BackendState.IDLE || cachedState == BackendState.LOADING) cachedState = BackendState.READY
		bus.emit(CanonicalBackendEvent.LOADED_METADATA)
		bus.emit(CanonicalBackendEvent.CAN_PLAY)
		// Once the item is ready, which is the first moment presentationSize and
		// the access log answer anything and there is a rendition to decide about.
		applyHdrDecision()
	}

	// AVFoundation converts HDR for an SDR screen in the display pipeline rather
	// than on request: EDR compositing maps highlights into the headroom the panel
	// actually has, which is why appleDisplayIsHdr reads that headroom to answer
	// the other half of this. There is no per-item switch to set and none needed —
	// AVPlayerItem.videoComposition, the one API that could force BT.709 output,
	// is not honoured for HLS at all, and HLS is what NoMercy serves.
	//
	// So ToneMap here means "proceed, the platform converts" rather than "convert",
	// and reporting true is what stops the decision falling through to a refusal
	// for a picture the system would have shown correctly.
	override val canToneMapHdrToSdr: Boolean = true

	private var hdrFallback: HdrOnSdrFallback = HdrOnSdrFallback.Play

	override fun hdrOnSdrFallback(fallback: HdrOnSdrFallback) {
		hdrFallback = fallback
	}

	private var refusedAsUnplayable: Boolean = false

	private fun applyHdrDecision() {
		when (
			val decision: HdrDecision =
				hdrDecision(
					levels = qualityLevels(),
					displayHdr = appleDisplayIsHdr(),
					backendCanToneMap = canToneMapHdrToSdr,
					fallback = hdrFallback,
				)
		) {
			HdrDecision.AsIs -> Unit
			is HdrDecision.CapTo -> quality(decision.level)
			HdrDecision.ToneMap -> Unit
			// Unreachable while canToneMapHdrToSdr is true, and named rather than
			// folded into an else so it stops compiling the day that changes.
			HdrDecision.PlayUnconverted -> Unit
			HdrDecision.Refuse -> refuseAsUnplayable()
		}
	}

	// Stopped as well as reported: an error nothing acts on would leave the
	// washed-out picture on screen next to a message saying it cannot be shown.
	private fun refuseAsUnplayable() {
		if (refusedAsUnplayable) return
		refusedAsUnplayable = true
		player.pause()
		bus.emit(CanonicalBackendEvent.ERROR, hdrFailure())
	}

	private fun reportTimeControlChanges() {
		when (player.timeControlStatus) {
			AVPlayerTimeControlStatusPlaying ->
				if (cachedState != BackendState.PLAYING) {
					cachedState = BackendState.PLAYING
					bus.emit(CanonicalBackendEvent.PLAYING)
				}
			// Waiting is AVFoundation saying it wants to play and cannot yet,
			// which is the same thing every other engine calls waiting.
			AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate -> reportWaiting()
			AVPlayerTimeControlStatusPaused -> cachedState = BackendState.PAUSED
			else -> Unit
		}
	}

	private fun reportWaiting() {
		if (cachedState == BackendState.LOADING || watching.hasFailed) return
		cachedState = BackendState.LOADING
		bus.emit(CanonicalBackendEvent.WAITING)
	}

	// CMTime is indefinite before the asset is read, and CMTimeGetSeconds gives
	// NaN for it. NaN reaching a scrubber draws nothing and explains nothing.
	private fun refreshCache() {
		cachedTime = CMTimeGetSeconds(player.currentTime()).takeIf { it.isFinite() && it > 0 } ?: 0.0
		updateLength(knownSeconds(activeItem(player.currentItem)), announcedCanPlay)
		cachedVolume = player.volume
		cachedRate = player.rate.toDouble()
		followLive()
	}

	internal fun updateLength(
		seconds: Double,
		ready: Boolean,
	) {
		val firstLength = cachedDuration == 0.0 && seconds > 0.0
		signs.length(seconds)
		cachedDuration = seconds
		if (ready && firstLength) bus.emit(CanonicalBackendEvent.DURATION_CHANGE)
	}

	// A ready item with an indefinite duration that has not ended. The previous load's item does not count.
	private fun followLive() {
		val item: AVPlayerItem? = player.currentItem?.takeIf { it.asset == requestedAsset }
		// An item that is opening or failed says nothing, so the last answer stands.
		if (item != null && item.status != AVPlayerItemStatusReadyToPlay) return
		val playing = item?.takeUnless { it == endedItem }
		val isOpen = playing != null && isOpenDuration(CMTimeGetSeconds(playing.duration))
		if (isOpen) signs.live()
		if (isOpen == cachedLive) return

		cachedLive = isOpen
		if (isOpen) item?.setPreferredForwardBufferDuration(liveSync.forwardBuffer)
		bus.emit(CanonicalBackendEvent.LIVE)
	}

	override fun isLive(): Boolean = cachedLive

	private var liveSync: LiveSyncOptions = LiveSyncOptions()

	override fun setLiveSync(options: LiveSyncOptions) {
		liveSync = options
	}
}

internal fun isOpenDuration(seconds: Double): Boolean = seconds.isNaN() || seconds == Double.POSITIVE_INFINITY

// Zero while the item has no length of its own, a live one included.
@OptIn(ExperimentalForeignApi::class)
private fun knownSeconds(item: AVPlayerItem?): Double =
	item
		?.duration
		?.let { CMTimeGetSeconds(it) }
		?.takeIf { it.isFinite() && it > 0 }
		?: 0.0

@OptIn(ExperimentalForeignApi::class)
private fun followFromLiveEdge(
	item: AVPlayerItem,
	liveSync: LiveSyncOptions,
) {
	item.setAutomaticallyPreservesTimeOffsetFromLive(true)
	item.setConfiguredTimeOffsetFromLive(CMTimeMakeWithSeconds(liveSync.targetLatency, NANOS_PER_SECOND))
}

// The caller's headers go on every request the asset makes, segments included.
// The key is public in AVAsset.h; without it a signed library does not play.
private fun assetFor(
	url: String,
	headers: Map<String, String>,
): AVURLAsset? {
	val options: Map<Any?, *>? =
		headers
			.takeIf { it.isNotEmpty() }
			?.let { mapOf<Any?, Any?>(HTTP_HEADER_FIELDS_KEY to it) }
	return NSURL.URLWithString(url)?.let { AVURLAsset(uRL = it, options = options) }
}

// A film plays on behind the lock screen. A television keeps its own standby.
private fun playOnUnseen(player: AVPlayer) {
	if (UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomTV) return
	player.setAudiovisualBackgroundPlaybackPolicy(AVPlayerAudiovisualBackgroundPlaybackPolicyContinuesIfPossible)
}
