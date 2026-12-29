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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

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

	private var started: Boolean = false
	private var connected: Boolean = false
	private var device: String? = null
	private var duration: Double? = null
	private var loading: Boolean = false
	private var heldSeek: Double? = null
	private var renewing: Boolean = false

	// The answer of an older load changes nothing once a newer one was asked.
	private var loadNumber: Int = 0
	private var pendingAnswer: CompletableDeferred<String?>? = null

	private val events: GoogleCastEvents =
		object : GoogleCastEvents {
			override fun onAvailability(available: Boolean) = tell(CastSenderEvents.Availability(available))

			override fun onSession(
				deviceName: String?,
				contentId: String?,
			) = joined(deviceName, contentId)

			override fun onSessionFailed(reason: String) = failed(reason)

			override fun onSessionEnded() = ended()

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
		if (started) framework.stop()
		started = false
		connected = false
		device = null
		listeners.clear()
		messageListeners.clear()
	}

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
		loading = true
		heldSeek = null
		val answer = CompletableDeferred<String?>()

		val credentials: CastCredentials? = askCredentials()
		if (number != loadNumber || !connected) return
		pendingAnswer = answer
		send(media.toLoad(positionSeconds, credentials), answer)
		val result: LoadAnswer? = withTimeoutOrNull(CAST_ANSWER_MS) { LoadAnswer(answer.await()) }

		if (number != loadNumber || !connected) return
		loading = false
		if (result == null) throw GoogleCastException("cast load got no answer")
		result.reason?.let { throw GoogleCastException(it) }
		heldSeek?.let(::seek)
		heldSeek = null
	}

	// A reason that repeats the sign-in data is not passed on.
	private fun send(
		load: GoogleCastLoad,
		answer: CompletableDeferred<String?>,
	) {
		val secret: String? = load.credentials?.credentials?.takeIf { it.isNotEmpty() }
		framework.load(load) { reason ->
			val leaks: Boolean = secret != null && reason?.contains(secret) == true
			answer.complete(if (leaks) "cast load failed" else reason)
		}
	}

	override suspend fun sendMessage(
		namespace: String,
		json: String,
	) {
		if (connected) framework.send(namespace, json)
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

	private fun control(command: GoogleCastControl) {
		if (connected) framework.control(command)
	}

	private fun seek(positionSeconds: Double) {
		val end: Double = duration ?: Double.MAX_VALUE
		control(GoogleCastControl.Seek(positionSeconds.coerceIn(0.0, end)))
	}

	private fun joined(
		deviceName: String?,
		contentId: String?,
	) {
		if (connected) return
		connected = true
		device = deviceName
		// Before Connected, so a sender that routes playback does not load what already plays.
		contentId?.let { tell(CastSenderEvents.MediaChanged(it)) }
		tell(CastSenderEvents.Connected(deviceName.orEmpty()))
	}

	private fun failed(reason: String) {
		tell(CastSenderEvents.Failed(GoogleCastException(reason), reason))
	}

	private fun ended() {
		if (!connected) return
		connected = false
		device = null
		duration = null
		loading = false
		heldSeek = null
		// Nothing answers a load once its session is gone.
		pendingAnswer?.complete(null)
		pendingAnswer = null
		tell(CastSenderEvents.Disconnected)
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
		if (answer == null) failed(CREDENTIALS_UNAVAILABLE)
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

/** A Google Cast call that failed. The message is the SDK's reason and never holds sign-in data. */
public class GoogleCastException(
	message: String,
) : RuntimeException(message)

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
		customData = (extras["customData"] as? Map<*, *>)?.toJsonElement()?.toString(),
		credentials = credentials,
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
