// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import tv.nomercy.player.core.device.BitPerfectSession
import tv.nomercy.player.core.device.BitPerfectState
import tv.nomercy.player.core.device.DeviceHost
import tv.nomercy.player.core.device.EngineSound

private const val LOG_TAG = "nm-audio-backend"

// Two engines, swapped rather than promoted.
//
// A crossfade needs both tracks audible at once and an ExoPlayer plays one, so
// there are two — and when a fade finishes, the one that faded in simply becomes
// the current one. Moving media between engines instead would restart playback
// at the exact moment the listener is meant to hear a seamless join.
//
// Delegation is written out rather than declared with `by`, because the target
// changes: `by` binds once at construction and would keep answering from the
// engine that just faded out. Every call below reads `current` at the moment it
// is made, which is the whole mechanism.
public class ExoPlayerAudioBackend(
	private val context: android.content.Context,
	private val scope: CoroutineScope? = null,
) : AudioBackend {
	init {
		captureApplicationContext(context)
	}

	// One processor per engine, because a biquad carries history and two
	// streams sharing one filter would smear the outgoing track into the
	// incoming one for the length of a crossfade.
	private var currentEqualiser = BiquadEqAudioProcessor()
	private var standbyEqualiser: BiquadEqAudioProcessor? = null

	private val bitPerfect =
		BitPerfectSession(context) { refused -> Log.w(LOG_TAG, "The system refused sound that is not mixed", refused) }
	private var currentSound: EngineSound = soundOf(currentEqualiser)
	private var standbySound: EngineSound? = null

	private fun soundOf(equaliser: BiquadEqAudioProcessor): EngineSound =
		bitPerfect.newEngine(equaliser::changesSound).also { sound ->
			equaliser.onChangesSound = sound::judgeAgain
		}

	private var current: ExoPlayerVideoBackend =
		ExoPlayerVideoBackend(context, scope, currentEqualiser, videoEffect = null, currentSound)

	init {
		bitPerfect.heard(currentSound)
	}

	override fun bitPerfect(wished: Boolean): Unit = bitPerfect.wish(wished)

	override fun audioFocusLost(isLost: Boolean): Unit = bitPerfect.focusLost(isLost)

	override val bitPerfectState: StateFlow<BitPerfectState> get() = bitPerfect.state

	override val deviceHost: DeviceHost? get() = current.deviceHost

	private val routes = PairedAudioRouter({ current.outputRouter }, { standby?.outputRouter })
	override val outputRouter: AudioOutputRouter get() = routes

	override val reportsPlayingBeforeOutput: Boolean = true

	private var standby: ExoPlayerVideoBackend? = null

	@Volatile private var isReleased: Boolean = false

	// Forwarded to every underlying [ExoPlayerVideoBackend] this class owns —
	// `current` above, and `standby` wherever [loadSecondary] builds one.
	// Nothing here had this seam at all until now: every music request went out
	// with no Authorization header and the server correctly 401'd it
	// (confirmed live, real TV, 2026-08-12 — `HttpDataSource$InvalidResponseCodeException:
	// Response code: 401`, found only after fixing the two earlier bugs that
	// were masking it: setup() never called, and the queue silently no-op'ing
	// while IDLE). [ExoPlayerVideoBackend] already has this exact seam
	// (`authHeaders.provider`); this class just never had a way to reach it.
	public var authHeaderProvider: () -> Map<String, String> = { emptyMap() }
		set(value) {
			field = value
			current.authHeaders.provider = value
			standby?.authHeaders?.provider = value
		}

	private val crossfader = EqualPowerCrossfader()

	private val plannedStart = PlannedStart()

	// The listeners a caller registered follow the swap. Without this, a chrome
	// that subscribed before the first transition stops hearing anything the
	// moment one happens — which looks like a player that died mid-queue.
	private val subscriptions: MutableList<Pair<String, (Any?) -> Unit>> = mutableListOf()

	// The curve, applied to both engines and kept across a transition.
	//
	// A crossfade swaps which engine is audible. An equaliser bound to one of
	// them would go flat halfway through every track change and come back on
	// the next — heard as the tone shifting under the music, which is the last
	// thing anyone would look for in a queue.
	//
	// Settings are fanned out; filter state is not. Both engines get the same
	// numbers and each keeps its own history.
	private val equaliserGraph =
		FannedGraph(
			targets = { listOfNotNull(currentEqualiser.graph(), standbyEqualiser?.graph()) },
			audible = { currentEqualiser.graph() },
		)

	override fun audioGraph(): AudioDspGraph = equaliserGraph

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	): Unit = current.load(url, opts)

	override suspend fun play(): Unit = current.play()

	override fun pause(): Unit = current.pause()

	override fun stop(): Unit = current.stop()

	// Both engines, not just the one playing. This backend keeps a retired
	// engine as the standby for the next crossfade, so releasing only `current`
	// would leave a whole ExoPlayer — and the codec it holds — behind every
	// time a player is torn down.
	override fun release() {
		if (isReleased) return
		isReleased = true
		crossfader.cancel()
		current.release()
		standby?.release()
		standby = null
		bitPerfect.release()
	}

	override fun currentTime(): Double = current.currentTime()

	override fun currentTime(seconds: Double): Unit = current.currentTime(seconds)

	override fun duration(): Double = current.duration()

	override fun volume(): Float = current.volume()

	override fun volume(value: Float): Unit = crossfader.volume(current, value)

	override fun mute(): Unit = current.mute()

	override fun unmute(): Unit = current.unmute()

	override fun buffered(): Double = current.buffered()

	override fun playbackRate(): Double = current.playbackRate()

	override fun playbackRate(rate: Double): Unit = current.playbackRate(rate)

	override fun state(): BackendState = current.state()

	override fun audioTrack(): AudioTrack? = current.audioTrack()

	override fun on(
		event: String,
		fn: (Any?) -> Unit,
	) {
		subscriptions += event to fn
		current.on(event, fn)
	}

	override fun off(
		event: String,
		fn: (Any?) -> Unit,
	) {
		subscriptions.removeAll { it.first == event && it.second == fn }
		current.off(event, fn)
	}

	// Media3 can always decode a second stream. Whether the device has a codec
	// free for it is not something the engine can predict — it surfaces when
	// preparing fails, which is a better answer than a guess here.
	override fun supportsCrossfade(): Boolean = true

	override suspend fun loadSecondary(url: String): Unit = loadSecondary(url, emptyMap())

	override suspend fun loadSecondary(
		url: String,
		headers: Map<String, String>,
	) {
		if (isReleased) return
		val next: ExoPlayerVideoBackend = standby ?: newStandby()
		routes.prepareSecondaryOrThrow()
		next.volume(0f)
		next.load(url, LoadOptions(headers = headers).also { it.headerGate = current.authHeaders.gate })
	}

	private fun newStandby(): ExoPlayerVideoBackend {
		val equaliser = BiquadEqAudioProcessor()
		val sound: EngineSound = soundOf(equaliser)
		equaliserGraph.adopt(equaliser.graph())
		val engine = ExoPlayerVideoBackend(context, scope, equaliser, videoEffect = null, sound)
		engine.authHeaders.provider = authHeaderProvider
		standbyEqualiser = equaliser
		standbySound = sound
		standby = engine
		return engine
	}

	override fun audioClock(): Double = plannedStart.now()

	override suspend fun crossfade(
		durationMs: Long,
		curve: CrossfadeCurve,
		atSeconds: Double?,
	) {
		if (atSeconds != null && !plannedStart.awaitStart(atSeconds)) return
		crossfade(durationMs, curve)
	}

	// Decoding the first frames before the fade starts is what stops a
	// crossfade beginning with silence: an engine asked to play and fade in the
	// same instant spends the first hundred milliseconds buffering.
	override suspend fun primeSecondary(seekMs: Long) {
		val next: ExoPlayerVideoBackend = standby ?: return
		if (seekMs > 0) next.currentTime(seekMs / MILLIS_PER_SECOND)
	}

	// Media3 reads as paused while it still opens the file, so data has to be there too.
	override fun secondaryReady(): Boolean {
		val next: ExoPlayerVideoBackend = standby ?: return false
		return next.state() == BackendState.PAUSED && next.buffered() > 0.0
	}

	override suspend fun crossfade(
		durationMs: Long,
		curve: CrossfadeCurve,
	) {
		val incoming: ExoPlayerVideoBackend = standby ?: return
		val outgoing: ExoPlayerVideoBackend = current
		val startVolume: Float = outgoing.volume()

		bitPerfect.fading(true)
		try {
			val landed: Boolean =
				crossfader.run(
					outgoing = BackendGain(outgoing),
					incoming = BackendGain(incoming),
					fade = EqualPowerCrossfader.Fade(startVolume, durationMs, curve),
				)

			if (landed) swapTo(incoming, retiring = outgoing)
		} finally {
			bitPerfect.fading(false)
		}
	}

	// The faded-in engine becomes the current one and the faded-out one becomes
	// the standby, reused for the next transition rather than released. A
	// release per track is a codec acquired and dropped per track, which on a
	// long queue is the thing that eventually fails.
	private fun swapTo(
		incoming: ExoPlayerVideoBackend,
		retiring: ExoPlayerVideoBackend,
	) {
		subscriptions.forEach { (event, fn) ->
			retiring.off(event, fn)
			incoming.on(event, fn)
		}
		// Before the stop, or the end of the retiring engine reads as the end of the music.
		standbySound?.let { incomingSound ->
			standbySound = currentSound
			currentSound = incomingSound
			bitPerfect.heard(incomingSound)
		}
		retiring.stop()
		current = incoming
		standby = retiring
		routes.swapped()
		standbyEqualiser?.let { incomingEqualiser ->
			standbyEqualiser = currentEqualiser
			currentEqualiser = incomingEqualiser
		}
		equaliserGraph.audibleChanged()
		// The new engine announced its track before anyone listened to it.
		subscriptions.filter { it.first == CanonicalBackendEvent.AUDIO_SELECTION_APPLIED }.forEach { it.second(null) }
	}

	override fun disposeSecondary() {
		plannedStart.cancel()
		crossfader.cancel()
		val next: ExoPlayerVideoBackend = standby ?: return
		standby = null
		standbyEqualiser = null
		standbySound?.let(bitPerfect::dropped)
		standbySound = null
		next.release()
	}

	override fun secondaryGain(): Float = standby?.volume() ?: 0f

	override fun secondaryGain(value: Float) {
		standby?.volume(value)
	}

	// Both handles, and the release the fader asks for is deliberately a no-op:
	// this backend reuses the retired engine as the next standby, so tearing it
	// down here would mean building a fresh one for every track.
	private class BackendGain(
		private val backend: ExoPlayerVideoBackend,
	) : GainSink {
		override fun gain(): Float = backend.volume()

		override fun gain(value: Float): Unit = backend.volume(value)

		override suspend fun play(): Unit = backend.play()

		override fun releaseAfterFade(): Unit = Unit
	}

	private companion object {
		const val MILLIS_PER_SECOND = 1000.0
	}
}
