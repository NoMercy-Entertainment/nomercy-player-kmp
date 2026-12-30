// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.drm.DrmPlugin
import tv.nomercy.player.core.errors.CoreErrorCodes
import tv.nomercy.player.core.errors.PlayerError
import tv.nomercy.player.core.errors.redacted
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.plugin.Plugin
import tv.nomercy.player.core.plugin.PluginManifest
import tv.nomercy.player.core.plugin.TransportCommands
import tv.nomercy.player.core.plugin.VolumeCommands
import tv.nomercy.player.core.plugins.session.MediaSessionEventKeys
import tv.nomercy.player.core.plugins.session.MediaSessionMetadata
import tv.nomercy.player.core.ports.UrlCategory
import tv.nomercy.player.core.ports.UrlResolution
import tv.nomercy.player.core.ports.playbackMillis

/**
 * Playing on something else in the room.
 *
 * The same `cast-sender` id the web plugin has and the same shape: connect,
 * hand the current item to the receiver, forward transport commands to it while
 * it is playing, and give playback back when it goes away.
 *
 * WHAT the receiver is belongs to [CastSession], not here. The web talks to the
 * Chromecast framework because that is what a browser can reach; an Android
 * client talks to Play Services and an Apple one to AVRoutePickerView, and none
 * of those may be linked from core. This plugin is the behaviour all three
 * share, which is also what lets the disconnect and resume paths be tested
 * without a television in the room.
 *
 * A null session is the web plugin's unsupported branch: [CastSenderEvents.Unsupported]
 * goes out once and nothing else happens. Playback is never blocked by a casting
 * scheme that could not run.
 */
@Suppress("TooManyFunctions")
// One entry point per transport command plus the web's routing hooks; split, the two halves would share all state.
public open class CastSenderPlugin(
	private val commands: TransportCommands,
	private val volume: VolumeCommands,
	private val session: CastSession? = null,
	private val opts: CastSenderOptions = CastSenderOptions(),
) : Plugin<CastSenderOptions>() {
	public companion object Manifest : PluginManifest {
		override val id: String = "cast-sender"

		// Two, matching the web plugin this mirrors.
		override val version: String = "2.0.0"

		/** What an item is sent as when it does not say. */
		public const val DEFAULT_CONTENT_TYPE: String = "video/mp4"

		private const val VOLUME_SCALE: Double = 100.0
	}

	override val manifest: PluginManifest get() = Manifest

	override val options: CastSenderOptions get() = opts

	/**
	 * Where the receiver last said it was.
	 *
	 * Kept because it is the position a viewer resumes at locally when the
	 * receiver goes away, and the local player's own clock is frozen at
	 * whatever it read when the session began.
	 */
	private var remotePositionSeconds: Double? = null

	private var connected: Boolean = false

	private var lastSentContentId: String? = null

	// The current item's url and the address the receiver gets for it.
	private var currentAddress: Pair<String, String>? = null

	// The item whose load has not been answered yet, so a second tap does not load it again.
	private var loadingContentId: String? = null

	// A receiver repeats its end; only the change into ENDED advances anything.
	private var remoteEnded: Boolean = false

	private var stopObserving: (() -> Unit)? = null

	private var choices: CastChoices? = null

	private var sound: CastSound? = null

	/** Whether a receiver is connected. */
	public fun isConnected(): Boolean = connected

	/** Where the receiver is, in seconds. Zero before anything has been cast. */
	public fun remotePosition(): Double = remotePositionSeconds ?: 0.0

	private var available: Boolean = false

	private var device: String? = null

	// Null until the receiver says; a hand back with no report plays, as before.
	private var remotePaused: Boolean? = null

	private var routed: Boolean = false

	// Set by disconnect(stopReceiver = false): the receiver plays on, so the hand back stays paused.
	private var leavingReceiverOn: Boolean = false

	private val remoteListeners: MutableList<(CastRemoteChange) -> Unit> = mutableListOf()

	/** Whether a cast device can be reached right now. */
	public fun isAvailable(): Boolean = available

	/** The connected device's name, or null when no session is active. */
	public fun deviceName(): String? = device

	/** `true`: the subclass takes playback over in [attachRemote], and the base leaves the local player alone. */
	protected open fun routesPlayback(): Boolean = false

	/** Move playback to the receiver. Called once per session when [routesPlayback] is true. */
	protected open suspend fun attachRemote(remote: CastRemoteSession) {}

	/** Bring playback back from the receiver; `resume` false on dispose or when the options say so. */
	protected open fun detachRemote(resume: Boolean) {}

	/** The content type sent when neither the item nor the options name one. */
	protected open fun defaultContentType(): String = DEFAULT_CONTENT_TYPE

	/** The player's current item, as the receiver should load it. */
	protected open fun currentMediaInfo(): CastMediaInfo? =
		item()?.let { current ->
			CastMediaInfo(
				contentId = current.url,
				contentType = "",
				metadata = current.title?.let { title -> CastMediaMetadata(title = title) },
				extras =
					buildMap {
						receiverCustomData(
							current.backdrop,
							current.themeColor,
							brand = null,
						)?.let { put(CUSTOM_DATA, it) }
					},
			)
		}

	/** Ask the receiver for its screen (true) or dark (false). Nothing is sent without a connected session. */
	public fun screen(on: Boolean) {
		sendToReceiver(screenMessage(on))
	}

	/** Gives the receiver timed entries; it follows its own media clock, so titles change while this device sleeps. */
	public fun feed(entries: List<CastFeedEntry>) {
		sendToReceiver(feedMessage(entries))
	}

	/** Shows one entry on the receiver now, for a live stream whose metadata rotates. Needs a session. */
	public fun pushLive(entry: CastFeedEntry) {
		sendToReceiver(liveMessage(entry))
	}

	private fun sendToReceiver(json: String) {
		val target: CastSession = session ?: return
		if (!connected) return
		val namespace: String = opts.customReceiverNamespace ?: CAST_RECEIVER_NAMESPACE

		this.launch { runCatching { target.sendMessage(namespace, json) }.onFailure(::report) }
	}

	// A receiver error message on the library namespace becomes cast:error with its reason.
	private fun onReceiverMessage(raw: String) {
		val reason: String = receiverErrorReason(raw) ?: return
		failed(CastException(CoreErrorCodes.LOAD_FAILED, reason))
	}

	private fun unsupported(reason: String) {
		failed(CastException(CastErrorCodes.UNSUPPORTED, reason))
		emit(CastSenderEventKeys.Unsupported, CastSenderEvents.Unsupported(reason))
	}

	private val receiver: CastRemoteSession =
		object : CastRemoteSession {
			override fun currentTime(): Double = remotePosition()

			override fun isPaused(): Boolean = remotePaused ?: true

			override fun playsCurrentItem(): Boolean {
				val url: String = currentMediaInfo()?.contentId ?: return false
				val address: String = currentAddress?.takeIf { it.first == url }?.second ?: url
				return address == lastSentContentId
			}

			override suspend fun play() = forward { it.play() }

			override suspend fun pause() = forward { it.pause() }

			override suspend fun seek(seconds: Double) = forward { it.seekTo(seconds) }

			override suspend fun loadCurrentItem(
				startTime: Double,
				autoplay: Boolean,
			) {
				val media: CastMediaInfo = currentMediaInfo()?.addressed()?.withSidecars() ?: return
				choices?.reset(adopted = false)
				forward { session ->
					session.load(media.withDefaults(), startTime)
					lastSentContentId = media.contentId
					if (!autoplay) session.pause()
				}
			}

			override fun onChange(listener: (CastRemoteChange) -> Unit): () -> Unit {
				remoteListeners += listener
				return { remoteListeners -= listener }
			}
		}

	private suspend fun forward(command: suspend (CastSession) -> Unit) {
		val target: CastSession = session ?: return
		runCatching { command(target) }.onFailure(::report)
	}

	private fun CastMediaInfo.withDefaults(): CastMediaInfo = withDefaultsFrom(opts, defaultContentType())

	private suspend fun CastMediaInfo.withSidecars(): CastMediaInfo {
		val player: ComposedPlayer = attachedHost as? ComposedPlayer ?: return this
		return withSubtitles(player.subtitles(), player.subtitle()) { receiverUrl(it) }
	}

	// The receiver fetches from another device: every address goes to it whole.
	private suspend fun CastMediaInfo.addressed(): CastMediaInfo? {
		val address = receiverUrl(contentId)
		if (!canSend(address)) return null
		return copy(contentId = address, metadata = metadata?.addressedImages())
	}

	private fun canSend(address: String): Boolean {
		val player = attachedHost as? ComposedPlayer
		val protection = player?.getPlugin(DrmPlugin.id)
		val needsLicense = protection is DrmPlugin && protection.enabled() && protection.options.scheme.keySystem != null
		val defaultReceiver = session is GoogleCastSession && session.usesDefaultReceiver
		val reason =
			when {
				address.trimStart().substringBefore(':', "").lowercase() in LOCAL_SCHEMES -> "cast-local-address"
				defaultReceiver && needsLicense -> "cast-license-unsupported"
				else -> return true
			}
		unsupported(reason)
		return false
	}

	private suspend fun CastMediaMetadata.addressedImages(): CastMediaMetadata {
		val images: List<*> = extras[IMAGES] as? List<*> ?: return this
		val whole =
			images.mapNotNull { image ->
				val url = (image as? Map<*, *>)?.get("url") as? String
				url?.let { mapOf("url" to receiverUrl(it, UrlCategory.POSTER)) }
			}
		return copy(extras = extras + (IMAGES to whole))
	}

	// The web sender's receiverUrl: media joins the media base first, the CAST category joins the image base.
	private suspend fun receiverUrl(
		url: String,
		category: UrlCategory = UrlCategory.MEDIA,
	): String {
		if (category == UrlCategory.POSTER) return resolveUrl(url, category).href
		val base: String? = baseUrl()
		val joined: String = if (base == null) url else UrlResolution.resolve(url, base).href
		return resolveUrl(joined, UrlCategory.CAST).href
	}

	private fun notifyRemote(change: CastRemoteChange) {
		for (listener in remoteListeners.toList()) listener(change)
	}

	override fun use() {
		val remote: CastSession =
			session ?: run {
				unsupported("no cast session was supplied to this player")
				return
			}

		// A plugin added before setup has no settings yet, so they are read again at ready.
		remote.configure(playerOptions().cast, opts.chromecastAppId)
		on(CoreEvents.Ready) { remote.configure(playerOptions().cast, opts.chromecastAppId) }
		val stopEvents: () -> Unit = remote.observe(::onRemote)
		val stopMessages: () -> Unit =
			remote.observeMessages(opts.customReceiverNamespace ?: CAST_RECEIVER_NAMESPACE, ::onReceiverMessage)
		stopObserving = {
			stopEvents()
			stopMessages()
		}
		on(MediaSessionEventKeys.MetadataOnPlayer, ::followNowPlaying)
		followReceiver(remote)
		takeOverRunningSession(remote)
	}

	// The player's subtitle, audio track, speed and volume, to the receiver and back.
	private fun followReceiver(remote: CastSession) {
		val player: ComposedPlayer = attachedHost as? ComposedPlayer ?: return
		val start: (suspend () -> Unit) -> Unit = { block -> this.launch { block() } }
		val picked = CastChoices(player, remote, start, ::report)
		val heard = CastSound(player, remote, start)
		val stopSettings: (() -> Unit)? =
			remote.observeSettings {
				picked.heard(it)
				heard.heard(it)
			}
		picked.reports = stopSettings != null
		choices = picked
		sound = heard

		on(CoreEvents.Subtitle) { picked.chose(CastChoice.SUBTITLE) }
		on(CoreEvents.AudioTrack) { picked.chose(CastChoice.AUDIO) }
		on(CoreEvents.PlaybackRate) { picked.chose(CastChoice.RATE) }
		on(CoreEvents.Volume) { if (connected) heard.volumeChanged(it) }
		on(CoreEvents.Mute) { if (connected) heard.muteChanged(it) }

		val stopBefore: (() -> Unit)? = stopObserving
		stopObserving = {
			stopBefore?.invoke()
			stopSettings?.invoke()
		}
	}

	// A session that outlived the page or the screen is taken over like a new one, and only once.
	private fun takeOverRunningSession(remote: CastSession) {
		if (connected || !remote.isConnected()) return
		onConnected(CastSenderEvents.Connected(remote.deviceName().orEmpty()))
		// Its choices are followed, not overwritten.
		choices?.reset(adopted = true)
	}

	/** Maps now-playing metadata to what the receiver shows; override per library. */
	protected open fun nowPlayingMetadata(meta: MediaSessionMetadata): CastMediaMetadata =
		CastMediaMetadata(
			title = meta.title.orEmpty(),
			extras =
				buildMap {
					meta.artist?.takeIf { it.isNotEmpty() }?.let { put("subtitle", it) }
					if (meta.artwork.isNotEmpty()) put("images", meta.artwork.map { mapOf("url" to it.src) })
				},
		)

	// Only while the receiver plays this player's own media; anything else is left alone.
	private fun followNowPlaying(meta: MediaSessionMetadata) {
		val target: CastSession = session ?: return
		val contentId: String = lastSentContentId ?: return
		val url: String = currentMediaInfo()?.contentId?.takeIf { connected } ?: return

		this.launch {
			if (receiverUrl(url) == contentId) {
				val shown: CastMediaMetadata = nowPlayingMetadata(meta).addressedImages().withCustomData(meta)
				runCatching { target.updateNowPlaying(contentId, shown) }.onFailure(::report)
			}
		}
	}

	// Applied here, not in nowPlayingMetadata(), so a library override cannot drop what the receiver reads.
	private fun CastMediaMetadata.withCustomData(meta: MediaSessionMetadata): CastMediaMetadata {
		val data = receiverCustomData(meta.backdrop, meta.themeColor, opts.brand) ?: return this
		return copy(extras = extras + (CUSTOM_DATA to data))
	}

	override fun dispose() {
		if (routed) {
			routed = false
			detachRemote(resume = false)
		}
		stopObserving?.invoke()
		stopObserving = null
	}

	/** Opens the platform's picker. Does nothing when casting is unavailable. */
	public suspend fun connect() {
		val remote: CastSession = session ?: return
		runCatching { remote.connect() }.onFailure(::report)
	}

	public suspend fun disconnect(): Unit = disconnect(stopReceiver = true)

	/** [stopReceiver] false leaves the receiver playing; this player takes its position and stays paused. */
	public suspend fun disconnect(stopReceiver: Boolean) {
		val remote: CastSession = session ?: return
		leavingReceiverOn = !stopReceiver && connected
		runCatching { remote.disconnect(stopReceiver) }
			.onFailure {
				leavingReceiverOn = false
				report(it)
			}
	}

	/**
	 * Sends an item to the receiver, starting where the local player is.
	 *
	 * [lastSentContentId] stops the same item being reloaded: a receiver told to
	 * load what it is already playing starts it again from the beginning, which
	 * a viewer experiences as the film jumping back to the top on a reconnect.
	 */
	public suspend fun cast(
		media: CastMediaInfo,
		positionSeconds: Double,
	) {
		val remote: CastSession = session ?: return
		val whole = media.addressed() ?: return
		if (whole.contentId == lastSentContentId || whole.contentId == loadingContentId) return

		loadingContentId = whole.contentId
		choices?.reset(adopted = false)
		// Another item than the current one carries no files of this player.
		val current: Boolean = media.contentId == currentMediaInfo()?.contentId
		runCatching {
			remote.load((if (current) whole.withSidecars() else whole).withDefaults(), positionSeconds)
			lastSentContentId = whole.contentId
		}.onFailure(::report)
		if (loadingContentId == whole.contentId) loadingContentId = null
	}

	/**
	 * What the receiver said.
	 *
	 * Every branch here is also published on the player's bus, because a chrome
	 * subscribes to the player and not to a plugin it may not know is
	 * registered.
	 */
	private fun onRemote(event: CastSenderEvents) {
		when (event) {
			is CastSenderEvents.Availability -> {
				if (event.available == available) return
				available = event.available
				emit(CastSenderEventKeys.Availability, event)
			}

			is CastSenderEvents.Connected -> onConnected(event)

			is CastSenderEvents.Disconnected -> onDisconnected()

			is CastSenderEvents.Failed -> emit(CastSenderEventKeys.Failed, event)

			is CastSenderEvents.RemoteState -> onRemoteState(event)

			is CastSenderEvents.MediaChanged -> {
				lastSentContentId = event.contentId
				emit(CastSenderEventKeys.MediaChanged, event)
			}

			is CastSenderEvents.Unsupported -> emit(CastSenderEventKeys.Unsupported, event)
		}
	}

	// The receiver becomes the only output: a routing subclass takes playback
	// over, otherwise the local player is paused here.
	private fun onConnected(event: CastSenderEvents.Connected) {
		if (routed) return
		connected = true
		device = event.deviceName
		remotePositionSeconds = null
		remotePaused = null
		routed = routesPlayback()
		// The receiver named its media before this: the session was already running.
		choices?.reset(adopted = lastSentContentId != null)
		sound?.reset()
		emit(CastSenderEventKeys.Connected, event)
		opts.screen?.let(::screen)

		if (!routed) {
			commands.pause()
			return
		}

		this.launch {
			currentAddress = currentMediaInfo()?.contentId?.let { it to receiverUrl(it) }
			val address = currentAddress?.second
			if (address == null || canSend(address)) {
				runCatching { attachRemote(receiver) }.onFailure(::report)
			} else {
				routed = false
			}
		}
	}

	private fun onRemoteState(event: CastSenderEvents.RemoteState) {
		val moved: Boolean = event.time != remotePositionSeconds
		remotePositionSeconds = event.time

		val paused: Boolean? =
			when (event.state) {
				CastPlaybackState.PLAYING -> false
				CastPlaybackState.PAUSED, CastPlaybackState.ENDED -> true
				CastPlaybackState.BUFFERING -> remotePaused
			}
		val flipped: Boolean = paused != remotePaused
		remotePaused = paused
		emit(CastSenderEventKeys.RemoteState, event)

		if (moved) notifyRemote(CastRemoteChange.TIME)
		if (flipped) notifyRemote(CastRemoteChange.PAUSED)
		val ended: Boolean = event.state == CastPlaybackState.ENDED
		if (ended && !remoteEnded) notifyRemote(CastRemoteChange.ENDED)
		remoteEnded = ended
	}

	/**
	 * The receiver went away.
	 *
	 * Resuming seeks to where the RECEIVER was and keeps its play state: the
	 * local player was paused at connect, and its own position is where the
	 * film was when casting began.
	 */
	private fun onDisconnected() {
		if (!connected) return
		connected = false
		choices?.stop()
		device = null
		lastSentContentId = null
		loadingContentId = null
		remoteEnded = false
		val resumePosition = remotePositionSeconds
		val wasPaused = remotePaused == true
		remotePositionSeconds = null
		remotePaused = null
		val wasRouted = routed
		routed = false
		val leftOn = leavingReceiverOn
		leavingReceiverOn = false
		val resume = !leftOn && opts.resumeLocalOnDisconnect

		// The routing subclass hands back from its own copy of the receiver state.
		if (wasRouted) detachRemote(resume)
		remoteListeners.clear()
		emit(CastSenderEventKeys.Disconnected, Unit)

		val handedBackByUs: Boolean = resume && !wasRouted
		if (leftOn || handedBackByUs) handBack(resumePosition, paused = leftOn || wasPaused)
	}

	private fun handBack(
		positionSeconds: Double?,
		paused: Boolean,
	) {
		if (positionSeconds != null) commands.seekTo(playbackMillis(positionSeconds))
		if (paused) commands.pause() else commands.play()
	}

	// Forwarded to the receiver while it is connected, and to the local player
	// otherwise. One entry point per command so a chrome never has to ask which
	// of the two it is talking to — asking is how a pause button pauses a phone
	// that was already silent and leaves the television playing.
	public suspend fun play() {
		if (connected) {
			session?.let { remote -> runCatching { remote.play() }.onFailure(::report) }
		} else {
			commands.play()
		}
	}

	public suspend fun pause() {
		if (connected) {
			session?.let { remote -> runCatching { remote.pause() }.onFailure(::report) }
		} else {
			commands.pause()
		}
	}

	public suspend fun stop() {
		if (connected) {
			session?.let { remote ->
				// A stopped item is loaded again by the next cast.
				runCatching { remote.stop() }.onSuccess { lastSentContentId = null }.onFailure(::report)
			}
		} else {
			commands.stop()
		}
	}

	public suspend fun seekTo(positionSeconds: Double) {
		if (connected) {
			session?.let { remote -> runCatching { remote.seekTo(positionSeconds) }.onFailure(::report) }
			return
		}

		commands.seekTo(playbackMillis(positionSeconds))
	}

	/** 0..100, the player's own scale, converted once here rather than by callers. */
	public suspend fun setVolume(level: Int) {
		if (connected) {
			session?.let { remote ->
				runCatching { remote.setVolume(level / VOLUME_SCALE) }.onFailure(::report)
			}
			return
		}

		volume.volume(level)
	}

	public suspend fun setMuted(muted: Boolean) {
		if (connected) {
			session?.let { remote -> runCatching { remote.setMuted(muted) }.onFailure(::report) }
			return
		}

		if (muted) volume.mute() else volume.unmute()
	}

	// Reported rather than thrown. A receiver refusing a command is not a reason
	// for the player to stop: the viewer is still watching something, and an
	// exception out of a forwarded pause would take the chrome down with it.
	private fun report(cause: Throwable) {
		logger.warn("cast command failed: ${cause.message?.let(::redacted)}")
		failed(cause as? PlayerError ?: CastException(CastErrorCodes.REFUSED, cause.message ?: "cast-failed", cause))
	}

	private fun failed(error: PlayerError) {
		emit(CastSenderEventKeys.Failed, CastSenderEvents.Failed(error, error.message))
	}
}

private val LOCAL_SCHEMES = setOf("blob", "file", "content", "filesystem", "android.resource")

private fun CastMediaInfo.withDefaultsFrom(
	opts: CastSenderOptions,
	fallbackType: String,
): CastMediaInfo =
	copy(
		contentType = contentType.ifBlank { opts.defaultContentType ?: streamContentType(contentId) ?: fallbackType },
		streamType = streamType ?: if (opts.live) CastStreamType.LIVE else CastStreamType.BUFFERED,
		extras = withReceiverData(opts.brand),
	)

// The brand rides every load, next to whatever customData the item already carries.
private fun CastMediaInfo.withReceiverData(brand: CastBrand?): Map<String, Any?> {
	val data = receiverCustomData(backdrop = null, themeColor = null, brand = brand, existing = extras[CUSTOM_DATA])
	return if (data == null) extras else extras + (CUSTOM_DATA to data)
}

// The streaming type a path names, the web sender's rule.
private fun streamContentType(url: String): String? {
	val path: String = url.substringBefore('?').substringBefore('#')
	return when {
		path.endsWith(".m3u8", ignoreCase = true) -> "application/x-mpegURL"
		path.endsWith(".mpd", ignoreCase = true) -> "application/dash+xml"
		else -> null
	}
}

internal const val CUSTOM_DATA: String = "customData"
private const val IMAGES: String = "images"
