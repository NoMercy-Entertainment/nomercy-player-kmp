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
import com.google.android.gms.cast.CredentialsData
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.CastState
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import org.json.JSONObject
import tv.nomercy.player.core.plugins.cast.CAST_RECEIVER_NAMESPACE
import tv.nomercy.player.core.plugins.cast.CastCredentials
import tv.nomercy.player.core.plugins.cast.CastPlaybackState
import tv.nomercy.player.core.plugins.cast.CastStreamType
import tv.nomercy.player.core.plugins.cast.GoogleCastControl
import tv.nomercy.player.core.plugins.cast.GoogleCastEvents
import tv.nomercy.player.core.plugins.cast.GoogleCastFramework
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad

private const val PROGRESS_INTERVAL_MS: Long = 1000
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

	private val sessions =
		CastSessionListener(
			joined = ::joined,
			failed = { code -> events?.onSessionFailed("cast-start-failed-$code") },
			ended = {
				leaveClient()
				events?.onSessionEnded()
			},
		)

	private val status =
		object : RemoteMediaClient.Callback() {
			override fun onStatusUpdated() = report()
		}

	private val progress = RemoteMediaClient.ProgressListener { _, _ -> report() }

	override fun start(
		receiverApplicationId: String,
		androidReceiverCompatible: Boolean,
		events: GoogleCastEvents,
	): Unit =
		onMain {
			this.events = events
			val cast: CastContext = CastContext.getSharedInstance(context)
			cast.setReceiverApplicationId(receiverApplicationId)
			cast.addCastStateListener { state -> this.events?.onAvailability(state != CastState.NO_DEVICES_AVAILABLE) }
			cast.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
			events.onAvailability(cast.castState != CastState.NO_DEVICES_AVAILABLE)
			cast.sessionManager.currentCastSession?.takeIf { it.isConnected }?.let(::joined)
		}

	override fun stop(): Unit =
		onMain {
			events = null
			leaveClient()
			CastContext
				.getSharedInstance(context)
				.sessionManager
				.removeSessionManagerListener(sessions, CastSession::class.java)
		}

	override fun pickDevice(credentials: CastCredentials?): Unit =
		onMain {
			val data: CredentialsData.Builder = CredentialsData.Builder()
			credentials?.credentials?.let(data::setCredentials)
			credentials?.credentialsType?.let(data::setCredentialsType)
			CastContext.getSharedInstance(context).setLaunchCredentialsData(data.build())
			showPicker()
		}

	override fun endSession(stopReceiver: Boolean): Unit =
		onMain {
			CastContext.getSharedInstance(context).sessionManager.endCurrentSession(stopReceiver)
		}

	override fun load(
		load: GoogleCastLoad,
		done: (reason: String?) -> Unit,
	): Unit =
		onMain {
			val target: RemoteMediaClient? = client
			if (target == null) {
				done("cast-no-session")
			} else {
				target.load(load.toRequest()).setResultCallback { result ->
					done(if (result.status.isSuccess) null else "cast-load-failed-${result.status.statusCode}")
				}
			}
		}

	override fun control(command: GoogleCastControl): Unit =
		onMain {
			when (command) {
				GoogleCastControl.Play -> client?.play()
				GoogleCastControl.Pause -> client?.pause()
				GoogleCastControl.Stop -> client?.stop()
				is GoogleCastControl.Seek -> client?.seek(command.toOptions())
				is GoogleCastControl.Volume -> session()?.volume = command.level
				is GoogleCastControl.Muted -> session()?.isMute = command.muted
			}
		}

	override fun send(
		namespace: String,
		json: String,
	): Unit =
		onMain {
			session()?.sendMessage(namespace, json)
		}

	private fun session(): CastSession? = CastContext.getSharedInstance(context).sessionManager.currentCastSession

	private fun joined(session: CastSession) {
		leaveClient()
		client = session.remoteMediaClient?.also {
			it.registerCallback(status)
			it.addProgressListener(progress, PROGRESS_INTERVAL_MS)
		}
		session.setMessageReceivedCallbacks(customReceiverNamespace) { _, from, message -> events?.onMessage(from, message) }
		events?.onSession(session.castDevice?.friendlyName, client?.mediaInfo?.contentId)
	}

	private fun leaveClient() {
		client?.unregisterCallback(status)
		client?.removeProgressListener(progress)
		client = null
	}

	private fun report() {
		val target: RemoteMediaClient = client ?: return
		val state: CastPlaybackState = target.mediaStatus?.toState() ?: return
		events?.onStatus(
			target.approximateStreamPosition / MS_PER_SECOND,
			target.streamDuration / MS_PER_SECOND,
			state,
		)
	}

	private fun onMain(block: () -> Unit) {
		if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
	}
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

private fun GoogleCastLoad.toRequest(): MediaLoadRequestData {
	val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_GENERIC)
	title?.let { metadata.putString(MediaMetadata.KEY_TITLE, it) }
	subtitle?.let { metadata.putString(MediaMetadata.KEY_SUBTITLE, it) }
	images.forEach { metadata.addImage(WebImage(Uri.parse(it))) }

	val info =
		MediaInfo
			.Builder(contentId)
			.setContentType(contentType)
			.setStreamType(
				if (streamType == CastStreamType.LIVE) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED,
			).setMetadata(metadata)
	customData?.let { info.setCustomData(JSONObject(it)) }

	val request =
		MediaLoadRequestData
			.Builder()
			.setMediaInfo(info.build())
			.setAutoplay(autoplay)
			.setCurrentTime((positionSeconds * MS_PER_SECOND).toLong())
	credentials?.let {
		request.setCredentials(it.credentials)
		request.setCredentialsType(it.credentialsType)
	}
	return request.build()
}
