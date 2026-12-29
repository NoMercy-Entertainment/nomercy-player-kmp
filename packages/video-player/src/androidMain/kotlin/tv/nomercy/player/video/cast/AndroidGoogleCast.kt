// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.android.gms.cast.Cast
import com.google.android.gms.cast.CredentialsData
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.CastState
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.api.PendingResult
import com.google.android.gms.common.images.WebImage
import org.json.JSONObject
import tv.nomercy.player.core.plugins.cast.CAST_RECEIVER_NAMESPACE
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.CastPlaybackState
import tv.nomercy.player.core.plugins.cast.CastReceiverSettings
import tv.nomercy.player.core.plugins.cast.CastStreamType
import tv.nomercy.player.core.plugins.cast.CastTrack
import tv.nomercy.player.core.plugins.cast.CastTrackType
import tv.nomercy.player.core.plugins.cast.GoogleCastControl
import tv.nomercy.player.core.plugins.cast.GoogleCastEvents
import tv.nomercy.player.core.plugins.cast.GoogleCastFramework
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.core.ports.captureApplicationContext

private const val PROGRESS_INTERVAL_MS: Long = 1000
private const val NO_SESSION: String = "cast-no-session"
private const val MS_PER_SECOND: Double = 1000.0

/**
 * [GoogleCastFramework] over Play Services, for an Android phone.
 *
 * The receiver id and the native receiver choice come from the app's
 * [GoogleCastOptionsProvider]; the id given at [start] replaces it when it differs.
 * [showPicker] opens the app's device picker, which needs its activity.
 */
public class AndroidGoogleCast(
	private val context: Context,
	private val customReceiverNamespace: String = CAST_RECEIVER_NAMESPACE,
	private val showPicker: () -> Unit,
) : GoogleCastFramework {
	private val main = Handler(Looper.getMainLooper())
	private var events: GoogleCastEvents? = null
	private var client: RemoteMediaClient? = null

	init {
		captureApplicationContext(context)
	}

	private val sessions =
		CastSessionListener(
			starting = { events?.onSessionStarting() },
			joined = ::joined,
			failed = { code -> events?.onSessionFailed("cast-start-failed-$code") },
			// Zero is the SDK's word for an end somebody asked for.
			ended = { code ->
				leaveClient()
				events?.onSessionEnded("cast-session-lost-$code".takeIf { code != 0 })
			},
		)

	private val status =
		object : RemoteMediaClient.Callback() {
			override fun onStatusUpdated() = report()
		}

	private val progress = RemoteMediaClient.ProgressListener { _, _ -> report() }

	private var listened: CastSession? = null

	private val device =
		object : Cast.Listener() {
			override fun onVolumeChanged() = reportSettings()
		}

	override fun start(
		receiverApplicationId: String,
		androidReceiverCompatible: Boolean,
		events: GoogleCastEvents,
	): Unit =
		onMain {
			this.events = events
			castContext()?.let { listen(it, receiverApplicationId) } ?: unavailable()
		}

	private fun listen(
		cast: CastContext,
		receiverApplicationId: String,
	) {
		cast.setReceiverApplicationId(receiverApplicationId)
		cast.addCastStateListener { state -> events?.onAvailability(state != CastState.NO_DEVICES_AVAILABLE) }
		cast.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
		events?.onAvailability(cast.castState != CastState.NO_DEVICES_AVAILABLE)
		cast.sessionManager.currentCastSession
			?.takeIf { it.isConnected }
			?.let(::joined)
	}

	override fun stop(): Unit =
		onMain {
			events = null
			leaveClient()
			castContext()?.sessionManager?.removeSessionManagerListener(sessions, CastSession::class.java)
		}

	override fun pickDevice(credentials: CastCredentials?): Unit =
		onMain {
			val data: CredentialsData.Builder = CredentialsData.Builder()
			credentials?.credentials?.let(data::setCredentials)
			credentials?.credentialsType?.let(data::setCredentialsType)
			castContext()?.let {
				it.setLaunchCredentialsData(data.build())
				showPicker()
			} ?: unavailable()
		}

	override fun endSession(stopReceiver: Boolean): Unit =
		onMain {
			castContext()?.sessionManager?.endCurrentSession(stopReceiver)
		}

	override fun load(
		load: GoogleCastLoad,
		done: (reason: String?) -> Unit,
	): Unit =
		onMain {
			val target: RemoteMediaClient? = client
			if (target == null) {
				done(NO_SESSION)
			} else {
				target.load(load.toRequest()).setResultCallback { result ->
					done(if (result.status.isSuccess) null else "cast-load-failed-${result.status.statusCode}")
				}
			}
		}

	override fun control(
		command: GoogleCastControl,
		done: (reason: String?) -> Unit,
	): Unit =
		onMain {
			when (command) {
				GoogleCastControl.Play -> client?.play().tell("play", done)
				GoogleCastControl.Pause -> client?.pause().tell("pause", done)
				GoogleCastControl.Stop -> client?.stop().tell("stop", done)
				is GoogleCastControl.Seek -> client?.seek(command.toOptions()).tell("seek", done)
				is GoogleCastControl.Volume -> onDevice("volume", done) { it.volume = command.level }
				is GoogleCastControl.Muted -> onDevice("mute", done) { it.isMute = command.muted }
				is GoogleCastControl.ActiveTracks ->
					client?.setActiveMediaTracks(command.trackIds.toLongArray()).tell("tracks", done)
				is GoogleCastControl.PlaybackRate -> client?.setPlaybackRate(command.rate).tell("rate", done)
			}
		}

	override fun send(
		namespace: String,
		json: String,
		done: (reason: String?) -> Unit,
	): Unit =
		onMain {
			session()?.sendMessage(namespace, json)?.setResultCallback { status ->
				done(if (status.isSuccess) null else "cast-message-failed-${status.statusCode}")
			} ?: done(NO_SESSION)
		}

	private fun PendingResult<RemoteMediaClient.MediaChannelResult>?.tell(
		name: String,
		done: (reason: String?) -> Unit,
	) {
		if (this == null) return done(NO_SESSION)
		setResultCallback { result ->
			done(if (result.status.isSuccess) null else "cast-$name-failed-${result.status.statusCode}")
		}
	}

	// The device volume calls answer by throwing.
	private fun onDevice(
		name: String,
		done: (reason: String?) -> Unit,
		change: (CastSession) -> Unit,
	) {
		val target: CastSession = session() ?: return done(NO_SESSION)
		done(runCatching { change(target) }.fold({ null }, { "cast-$name-failed" }))
	}

	private fun session(): CastSession? = castContext()?.sessionManager?.currentCastSession

	// Play Services may be missing or too old, and the SDK then throws.
	private fun castContext(): CastContext? = runCatching { CastContext.getSharedInstance(context) }.getOrNull()

	private fun unavailable() {
		events?.onUnsupported("cast-sdk-unavailable")
	}

	private fun joined(session: CastSession) {
		leaveClient()
		client =
			session.remoteMediaClient?.also {
				it.registerCallback(status)
				it.addProgressListener(progress, PROGRESS_INTERVAL_MS)
			}
		session.setMessageReceivedCallbacks(customReceiverNamespace) { _, from, message -> events?.onMessage(from, message) }
		events?.onSession(session.castDevice?.friendlyName, client?.mediaInfo?.contentId)
		// The television's own volume keys change no media status.
		session.addCastListener(device)
		listened = session
	}

	private fun leaveClient() {
		listened?.removeCastListener(device)
		listened = null
		client?.unregisterCallback(status)
		client?.removeProgressListener(progress)
		client = null
	}

	private fun report() {
		val target: RemoteMediaClient = client ?: return
		target.mediaInfo?.contentId?.let { events?.onMediaChanged(it) }
		reportSettings()
		val state: CastPlaybackState = target.mediaStatus?.toState() ?: return
		events?.onStatus(
			target.approximateStreamPosition / MS_PER_SECOND,
			target.streamDuration / MS_PER_SECOND,
			state,
		)
	}

	private fun reportSettings() {
		val session: CastSession = session()?.takeIf { it.isConnected } ?: return
		events?.onSettings(session.toSettings(client?.mediaInfo, client?.mediaStatus))
	}

	private fun onMain(block: () -> Unit) {
		if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
	}
}

private fun CastSession.toSettings(
	info: MediaInfo?,
	status: MediaStatus?,
): CastReceiverSettings =
	CastReceiverSettings(
		volume = volume,
		muted = isMute,
		playbackRate = status?.playbackRate,
		tracks = info?.let { media -> media.mediaTracks.orEmpty().mapNotNull { it.toCastTrack() } },
		activeTrackIds = status?.activeTrackIds?.toList().orEmpty(),
	)

private fun MediaTrack.toCastTrack(): CastTrack? {
	val kind: CastTrackType =
		when (type) {
			MediaTrack.TYPE_AUDIO -> CastTrackType.AUDIO
			MediaTrack.TYPE_TEXT -> CastTrackType.TEXT
			else -> return null
		}
	return CastTrack(id, kind, language, name)
}

// The phone's load and the television's status give Google the same track.
internal fun CastTrack.toMediaTrack(): MediaTrack {
	val text: Boolean = type == CastTrackType.TEXT
	val track = MediaTrack.Builder(id, if (text) MediaTrack.TYPE_TEXT else MediaTrack.TYPE_AUDIO)
	if (text) track.setSubtype(MediaTrack.SUBTYPE_SUBTITLES)
	url?.let { track.setContentId(it) }
	contentType?.let { track.setContentType(it) }
	return track.setName(name).setLanguage(language).build()
}

private fun GoogleCastControl.Seek.toOptions(): MediaSeekOptions =
	MediaSeekOptions.Builder().setPosition((positionSeconds * MS_PER_SECOND).toLong()).build()

// Idle for any other reason than the item ending is not news to the sender.
private fun MediaStatus.toState(): CastPlaybackState? =
	when (playerState) {
		MediaStatus.PLAYER_STATE_PLAYING -> CastPlaybackState.PLAYING
		MediaStatus.PLAYER_STATE_PAUSED -> CastPlaybackState.PAUSED
		MediaStatus.PLAYER_STATE_BUFFERING, MediaStatus.PLAYER_STATE_LOADING -> CastPlaybackState.BUFFERING
		MediaStatus.PLAYER_STATE_IDLE ->
			CastPlaybackState.ENDED.takeIf { idleReason == MediaStatus.IDLE_REASON_FINISHED }
		else -> null
	}

private fun GoogleCastLoad.toMetadata(): MediaMetadata {
	val metadata =
		MediaMetadata(
			if (seriesTitle == null) MediaMetadata.MEDIA_TYPE_GENERIC else MediaMetadata.MEDIA_TYPE_TV_SHOW,
		)
	title?.let { metadata.putString(MediaMetadata.KEY_TITLE, it) }
	subtitle?.let { metadata.putString(MediaMetadata.KEY_SUBTITLE, it) }
	seriesTitle?.let { metadata.putString(MediaMetadata.KEY_SERIES_TITLE, it) }
	season?.let { metadata.putInt(MediaMetadata.KEY_SEASON_NUMBER, it) }
	episode?.let { metadata.putInt(MediaMetadata.KEY_EPISODE_NUMBER, it) }
	images.forEach { metadata.addImage(WebImage(Uri.parse(it))) }
	return metadata
}

private fun GoogleCastLoad.toRequest(): MediaLoadRequestData {
	val info =
		MediaInfo
			.Builder(contentId)
			.setContentType(contentType)
			.setStreamType(
				if (streamType == CastStreamType.LIVE) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED,
			).setMetadata(toMetadata())
	customData?.let { info.setCustomData(JSONObject(it)) }
	if (tracks.isNotEmpty()) info.setMediaTracks(tracks.map { it.toMediaTrack() })

	val request =
		MediaLoadRequestData
			.Builder()
			.setMediaInfo(info.build())
			.setAutoplay(autoplay)
			.setCurrentTime((positionSeconds * MS_PER_SECOND).toLong())
	if (activeTrackIds.isNotEmpty()) request.setActiveTrackIds(activeTrackIds.toLongArray())
	credentials?.let {
		request.setCredentials(it.credentials)
		request.setCredentialsType(it.credentialsType)
	}
	return request.build()
}
