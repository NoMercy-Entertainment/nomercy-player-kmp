// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import tv.nomercy.player.core.errors.CoreErrorCodes

/**
 * [CastSession] over Google Cast, for a web receiver and for a native television app alike.
 *
 * [config] names the receiver, whether a native one may be opened, and where the
 * sign-in data comes from. The data is asked for when the picker opens, with every
 * load, and again when the receiver says it ran out.
 */
public class GoogleCastSession(
	private val framework: GoogleCastFramework,
	private var config: CastConfig = CastConfig(),
	private val scope: CoroutineScope,
	private val customReceiverNamespace: String = CAST_RECEIVER_NAMESPACE,
) : CastSession {
	private val listeners: MutableList<(CastSenderEvents) -> Unit> = mutableListOf()
	private val messageListeners: MutableList<(String) -> Unit> = mutableListOf()
	private val settingsListeners: MutableList<(CastReceiverSettings) -> Unit> = mutableListOf()

	private var started: Boolean = false
	private var connected: Boolean = false
	private var device: String? = null
	private var duration: Double? = null
	private var loading: Boolean = false
	private var heldSeek: Double? = null
	private var renewing: Boolean = false

	// What this sender loaded or was last told, so only another title is news.
	private var playing: String? = null

	// The answer of an older load changes nothing once a newer one was asked.
	private var loadNumber: Int = 0
	private var pendingAnswer: CompletableDeferred<String?>? = null
	private var startWait: Job? = null

	// Set when the sender gave a start up, so what the SDK says about it later is not told twice.
	private var gaveUp: Boolean = false
	private var secret: String? = null

	private val events: GoogleCastEvents =
		object : GoogleCastEvents {
			override fun onAvailability(available: Boolean) = tell(CastSenderEvents.Availability(available))

			override fun onSession(
				deviceName: String?,
				contentId: String?,
			) = joined(deviceName, contentId)

			override fun onSessionStarting() = starting()

			override fun onSessionFailed(reason: String) {
				startWait?.cancel()
				if (!gaveUp) failed(CastErrorCodes.LAUNCH_FAILED, reason)
			}

			override fun onSessionEnded(reason: String?) = ended(reason)

			override fun onUnsupported(reason: String) {
				failed(CastErrorCodes.DISCOVERY_FAILED, reason)
				tell(CastSenderEvents.Unsupported(reason))
			}

			override fun onStatus(
				positionSeconds: Double,
				durationSeconds: Double?,
				state: CastPlaybackState,
			) {
				if (!connected) return
				duration = durationSeconds?.takeIf { it > 0.0 }
				tell(CastSenderEvents.RemoteState(positionSeconds, state))
			}

			override fun onMessage(
				namespace: String,
				json: String,
			) = received(namespace, json)

			// While a load runs the receiver still reports the item that is leaving.
			override fun onMediaChanged(contentId: String) {
				val settled: Boolean = connected && !loading
				if (!settled || contentId == playing) return
				playing = contentId
				tell(CastSenderEvents.MediaChanged(contentId))
			}

			override fun onSettings(settings: CastReceiverSettings) {
				val settled: Boolean = connected && !loading
				if (settled) settingsListeners.toList().forEach { it(settings) }
			}
		}

	/** Starts discovery. [observe] calls it, so an app only calls it to show the cast button early. */
	public fun start() {
		if (started) return
		started = true
		framework.start(
			config.receiverApplicationId ?: DEFAULT_CAST_RECEIVER_APP_ID,
			config.androidReceiverCompatible,
			events,
		)
	}

	/** Stops discovery and drops every listener. A running session on the receiver plays on. */
	public fun release() {
		finishLoad("cast-session-released")
		if (started) framework.stop()
		startWait?.cancel()
		started = false
		connected = false
		device = null
		listeners.clear()
		messageListeners.clear()
		settingsListeners.clear()
	}

	internal val usesDefaultReceiver: Boolean
		get() = (config.receiverApplicationId ?: DEFAULT_CAST_RECEIVER_APP_ID) == DEFAULT_CAST_RECEIVER_APP_ID

	override fun isConnected(): Boolean = connected

	override fun deviceName(): String? = device

	override suspend fun connect() {
		start()
		framework.pickDevice(askCredentials())
	}

	override suspend fun disconnect(): Unit = disconnect(stopReceiver = true)

	override suspend fun disconnect(stopReceiver: Boolean) {
		framework.endSession(stopReceiver)
	}

	// The receiver app is chosen when discovery starts, so an idle one starts again for another.
	override fun configure(
		config: CastConfig?,
		receiverApplicationId: String?,
	) {
		val before: CastConfig = this.config
		val next: CastConfig = config ?: before
		this.config = next.copy(receiverApplicationId = receiverApplicationId ?: next.receiverApplicationId)
		val moved: Boolean =
			this.config.receiverApplicationId != before.receiverApplicationId ||
				this.config.androidReceiverCompatible != before.androidReceiverCompatible
		val idle: Boolean = started && !connected
		if (moved && idle) {
			framework.stop()
			started = false
			start()
		}
	}

	override suspend fun load(
		media: CastMediaInfo,
		positionSeconds: Double,
	) {
		if (!connected) return
		val number: Int = ++loadNumber
		pendingAnswer?.complete(null)
		loading = true
		heldSeek = null
		val answer = CompletableDeferred<String?>()
		pendingAnswer = answer

		val credentials: CastCredentials? = askCredentials()
		if (answer.isCompleted) {
			// A replacement completes normally. A lost session carries its failure.
			answer.await()
			return
		}
		playing = media.contentId
		framework.load(media.toLoad(positionSeconds, credentials)) { reason ->
			answer.complete(reason?.let { scrub(it, secret, "cast-load-failed") })
		}
		val result: LoadAnswer? = withTimeoutOrNull(CAST_ANSWER_MS) { LoadAnswer(answer.await()) }

		if (number != loadNumber || !connected) return
		pendingAnswer = null
		loading = false
		if (result == null) throw CastException(CastErrorCodes.NO_ANSWER, "cast-load-no-answer")
		result.reason?.let { throw CastException(CastErrorCodes.REFUSED, it) }
		heldSeek?.let(::seek)
		heldSeek = null
	}

	override suspend fun sendMessage(
		namespace: String,
		json: String,
	) {
		if (connected) framework.send(namespace, json) { refused(it, "cast-message-failed") }
	}

	override fun observeMessages(
		namespace: String,
		listener: (String) -> Unit,
	): () -> Unit {
		if (namespace != customReceiverNamespace) return {}
		messageListeners += listener
		return { messageListeners -= listener }
	}

	override fun observe(listener: (CastSenderEvents) -> Unit): () -> Unit {
		listeners += listener
		start()
		return { listeners -= listener }
	}

	override suspend fun play(): Unit = control(GoogleCastControl.Play)

	override suspend fun pause(): Unit = control(GoogleCastControl.Pause)

	override suspend fun stop(): Unit = control(GoogleCastControl.Stop)

	// A seek during a load would act on the item that is leaving; the last one is kept.
	override suspend fun seekTo(positionSeconds: Double) {
		if (loading) {
			heldSeek = positionSeconds
		} else {
			seek(positionSeconds)
		}
	}

	override suspend fun setVolume(level: Double): Unit = control(GoogleCastControl.Volume(level.coerceIn(0.0, 1.0)))

	override suspend fun setMuted(muted: Boolean): Unit = control(GoogleCastControl.Muted(muted))

	// These two wait for the answer, so the player can go back to the old value on a refusal.
	override suspend fun setActiveTracks(trackIds: List<Long>) {
		if (!connected) return
		val command = GoogleCastControl.ActiveTracks(trackIds)
		framework.answered(command, "cast-tracks-failed", secret)?.let { if (connected) throw it }
	}

	override suspend fun setPlaybackRate(rate: Double) {
		if (!connected) return
		val command = GoogleCastControl.PlaybackRate(rate)
		framework.answered(command, "cast-rate-failed", secret)?.let { if (connected) throw it }
	}

	override fun observeSettings(listener: (CastReceiverSettings) -> Unit): () -> Unit {
		settingsListeners += listener
		return { settingsListeners -= listener }
	}

	private fun control(command: GoogleCastControl) {
		if (connected) framework.control(command) { refused(it, "cast-command-failed") }
	}

	private fun refused(
		reason: String?,
		instead: String,
	) {
		if (reason != null && connected) failed(CastErrorCodes.REFUSED, scrub(reason, secret, instead))
	}

	// The SDK never has to answer a start, so the wait is ours.
	private fun starting() {
		gaveUp = false
		startWait?.cancel()
		startWait =
			scope.launch {
				delay(CAST_ANSWER_MS)
				gaveUp = true
				failed(CastErrorCodes.LAUNCH_TIMEOUT, "cast-start-timeout")
				framework.endSession(true)
			}
	}

	private fun seek(positionSeconds: Double) {
		val end: Double = duration ?: Double.MAX_VALUE
		control(GoogleCastControl.Seek(positionSeconds.coerceIn(0.0, end)))
	}

	private fun joined(
		deviceName: String?,
		contentId: String?,
	) {
		startWait?.cancel()
		gaveUp = false
		if (connected) return
		connected = true
		device = deviceName
		playing = contentId
		// Before Connected, so a sender that routes playback does not load what already plays.
		contentId?.let { tell(CastSenderEvents.MediaChanged(it)) }
		tell(CastSenderEvents.Connected(deviceName.orEmpty()))
	}

	private fun failed(
		code: String,
		reason: String,
	) {
		tell(CastSenderEvents.Failed(CastException(code, reason), reason))
	}

	private fun ended(reason: String?) {
		startWait?.cancel()
		if (reason != null && !gaveUp) failed(CastErrorCodes.SESSION_LOST, reason)
		if (!connected) return
		connected = false
		device = null
		duration = null
		playing = null
		finishLoad(reason)
		tell(CastSenderEvents.Disconnected)
	}

	private fun finishLoad(reason: String?) {
		loadNumber++
		loading = false
		heldSeek = null
		val answer = pendingAnswer ?: return
		pendingAnswer = null
		if (reason == null) {
			answer.complete(null)
		} else {
			val failure = scrub(reason, secret, "cast-session-lost")
			answer.completeExceptionally(CastException(CastErrorCodes.SESSION_LOST, failure))
		}
	}

	private fun received(
		from: String,
		json: String,
	) {
		if (!connected || from != customReceiverNamespace) return
		if (isCastCredentialsRequest(json)) {
			renew()
			return
		}
		for (listener in messageListeners.toList()) listener(json)
	}

	// The app's function may fail; its cause is not passed on, it may hold the data.
	private suspend fun askCredentials(): CastCredentials? {
		val provider = config.credentials ?: return null
		val answer: ProviderAnswer? =
			runCatching { withTimeoutOrNull(CREDENTIALS_ANSWER_MS) { ProviderAnswer(provider()) } }
				.onFailure { if (it is CancellationException) throw it }
				.getOrNull()
		if (answer == null) failed(CoreErrorCodes.REFRESH_FAILED, CREDENTIALS_UNAVAILABLE)
		secret = answer?.credentials?.credentials?.takeIf { it.isNotEmpty() } ?: secret
		return answer?.credentials
	}

	// Asks that arrive while one runs share its answer.
	private fun renew() {
		if (renewing) return
		renewing = true
		scope.launch {
			try {
				askCredentials()?.let { sendMessage(customReceiverNamespace, castCredentialsMessage(it)) }
			} finally {
				renewing = false
			}
		}
	}

	private fun tell(event: CastSenderEvents) {
		for (listener in listeners.toList()) listener(event)
	}

	private class LoadAnswer(
		val reason: String?,
	)

	private class ProviderAnswer(
		val credentials: CastCredentials?,
	)
}

// The web library's wait for the app's sign-in function, and its reason code.
private const val CREDENTIALS_ANSWER_MS: Long = 4_000
private const val CREDENTIALS_UNAVAILABLE: String = "credentials-unavailable"

// A reason that repeats the sign-in data is not passed on.
private fun scrub(
	reason: String,
	secret: String?,
	instead: String,
): String = if (secret != null && reason.contains(secret)) instead else reason

// Null for a command that worked.
private suspend fun GoogleCastFramework.answered(
	command: GoogleCastControl,
	failure: String,
	secret: String?,
): CastException? {
	val answer = CompletableDeferred<String?>()
	control(command) { reason -> answer.complete(reason?.let { scrub(it, secret, failure) }) }
	val heard: Boolean = withTimeoutOrNull(CAST_ANSWER_MS) { answer.join() } != null
	if (!heard) return CastException(CastErrorCodes.NO_ANSWER, "$failure-no-answer")
	return answer.await()?.let { CastException(CastErrorCodes.REFUSED, it) }
}

private fun CastMediaInfo.toLoad(
	positionSeconds: Double,
	credentials: CastCredentials?,
): GoogleCastLoad =
	GoogleCastLoad(
		contentId = contentId,
		contentType = contentType,
		streamType = streamType ?: CastStreamType.BUFFERED,
		positionSeconds = positionSeconds,
		title = metadata?.title,
		subtitle = metadata?.extras?.get("subtitle") as? String,
		images = metadata?.extras?.get("images").imageUrls(),
		customData = (extras[CUSTOM_DATA] as? Map<*, *>)?.toJsonElement()?.toString(),
		tracks = (extras[TRACKS] as? List<*>).orEmpty().filterIsInstance<CastTrack>(),
		activeTrackIds = (extras[ACTIVE_TRACK_IDS] as? List<*>).orEmpty().filterIsInstance<Long>(),
		credentials = credentials,
		seriesTitle = metadata?.extras?.get("seriesTitle") as? String,
		season = metadata?.extras?.get("season") as? Int,
		episode = metadata?.extras?.get("episode") as? Int,
	)

private fun Any?.imageUrls(): List<String> =
	(this as? List<*>).orEmpty().mapNotNull { (it as? Map<*, *>)?.get("url") as? String }

private fun Any?.toJsonElement(): JsonElement =
	when (this) {
		is Map<*, *> ->
			JsonObject(entries.mapNotNull { (key, value) -> (key as? String)?.let { it to value.toJsonElement() } }.toMap())
		is List<*> -> JsonArray(map { it.toJsonElement() })
		is Boolean -> JsonPrimitive(this)
		is Number -> JsonPrimitive(this)
		is String -> JsonPrimitive(this)
		else -> JsonNull
	}
