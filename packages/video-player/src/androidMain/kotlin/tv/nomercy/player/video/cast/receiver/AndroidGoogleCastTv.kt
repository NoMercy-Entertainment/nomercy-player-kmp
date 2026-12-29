// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast.receiver

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.tv.CastReceiverContext
import com.google.android.gms.cast.tv.media.MediaException
import com.google.android.gms.cast.tv.media.MediaLoadCommandCallback
import com.google.android.gms.cast.tv.media.MediaManager
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import tv.nomercy.player.core.plugins.cast.CAST_RECEIVER_NAMESPACE
import tv.nomercy.player.core.ports.captureApplicationContext

/**
 * [GoogleCastTv] over Cast Connect.
 *
 * The app names a [GoogleCastReceiverOptionsProvider] subclass in its manifest,
 * declares the `LOAD` intent filter, and hands a launch or new intent to
 * [onNewIntent]. Call it on the main thread.
 */
public class AndroidGoogleCastTv(
	private val context: Context,
	private val customReceiverNamespace: String = CAST_RECEIVER_NAMESPACE,
) : GoogleCastTv {
	private var events: GoogleCastTvEvents? = null
	private var session: MediaSessionCompat? = null

	init {
		captureApplicationContext(context)
	}

	private val stopped =
		object : CastReceiverContext.EventCallback() {
			override fun onStopApplication() {
				events?.onStopped()
			}
		}

	private val loads =
		object : MediaLoadCommandCallback() {
			override fun onLoad(
				senderId: String?,
				request: MediaLoadRequestData,
			): Task<MediaLoadRequestData> = load(request)
		}

	override fun start(events: GoogleCastTvEvents) {
		this.events = events
		CastReceiverContext.initInstance(context)
		val receiver: CastReceiverContext = CastReceiverContext.getInstance()
		session = newSession().also { receiver.mediaManager.setSessionCompatToken(it.sessionToken) }
		receiver.mediaManager.setMediaLoadCommandCallback(loads)
		receiver.setMessageReceivedListener(customReceiverNamespace) { _, senderId, message ->
			events.onMessage(senderId.orEmpty(), message)
		}
		receiver.registerEventCallback(stopped)
		receiver.start()
	}

	override fun stop() {
		events = null
		session?.release()
		session = null
		val receiver: CastReceiverContext = CastReceiverContext.getInstance()
		receiver.removeMessageReceivedListener(customReceiverNamespace)
		receiver.unregisterEventCallback(stopped)
		receiver.stop()
	}

	/** True when the intent was a cast load or command and was taken. */
	public fun onNewIntent(intent: Intent): Boolean = manager().onNewIntent(intent)

	override fun publish(state: ReceiverStateEvent) {
		val active: MediaSessionCompat = session ?: return
		active.setMetadata(
			MediaMetadataCompat
				.Builder()
				.putString(MediaMetadataCompat.METADATA_KEY_TITLE, state.itemTitle)
				.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, state.durationMs)
				.build(),
		)
		active.setPlaybackState(playbackState(state.playbackState, state.positionMs))
		manager().broadcastMediaStatus()
	}

	override fun finished() {
		manager().mediaStatusModifier.setIdleReason(MediaStatus.IDLE_REASON_FINISHED)
		session?.setPlaybackState(playbackState("idle", 0))
		manager().broadcastMediaStatus()
	}

	override fun send(
		senderId: String?,
		json: String,
	) {
		val receiver: CastReceiverContext = CastReceiverContext.getInstance()
		val targets: List<String> = senderId?.let(::listOf) ?: receiver.senders.map { it.senderId }
		targets.forEach { receiver.sendMessage(customReceiverNamespace, it, json) }
	}

	private fun manager(): MediaManager = CastReceiverContext.getInstance().mediaManager

	private fun load(request: MediaLoadRequestData): Task<MediaLoadRequestData> {
		val answer = TaskCompletionSource<MediaLoadRequestData>()
		val handler: GoogleCastTvEvents? = events
		val load = request.toLoad()
		if (handler == null || load == null) {
			answer.setException(loadFailed())
			return answer.task
		}

		handler.onLoad(load) { outcome ->
			if (outcome is ReceiverOutcome.Accepted) {
				manager().mediaStatusModifier.clear()
				manager().setDataFromLoad(request)
				session?.isActive = true
				manager().broadcastMediaStatus()
				answer.setResult(request)
			} else {
				answer.setException(loadFailed())
			}
		}
		return answer.task
	}

	private fun newSession(): MediaSessionCompat =
		MediaSessionCompat(context, SESSION_TAG).apply {
			setCallback(RemoteButtons { command -> events?.onCommand(command) })
		}

	private companion object {
		const val SESSION_TAG: String = "google-cast-receiver"
	}
}

// The TV remote and every sender's play, pause, seek and stop arrive here.
private class RemoteButtons(
	private val send: (ReceiverCommand) -> Unit,
) : MediaSessionCompat.Callback() {
	override fun onPlay() = send(ReceiverCommand.Play)

	override fun onPause() = send(ReceiverCommand.Pause)

	override fun onStop() = send(ReceiverCommand.Stop)

	override fun onSeekTo(pos: Long) = send(ReceiverCommand.Seek(pos))

	override fun onSkipToNext() = send(ReceiverCommand.Next)

	override fun onSkipToPrevious() = send(ReceiverCommand.Previous)
}

private fun playbackState(
	name: String,
	positionMs: Long,
): PlaybackStateCompat {
	val state: Int =
		when (name) {
			"playing" -> PlaybackStateCompat.STATE_PLAYING
			"paused" -> PlaybackStateCompat.STATE_PAUSED
			"buffering" -> PlaybackStateCompat.STATE_BUFFERING
			else -> PlaybackStateCompat.STATE_NONE
		}
	val actions: Long =
		PlaybackStateCompat.ACTION_PLAY or
			PlaybackStateCompat.ACTION_PAUSE or
			PlaybackStateCompat.ACTION_PLAY_PAUSE or
			PlaybackStateCompat.ACTION_STOP or
			PlaybackStateCompat.ACTION_SEEK_TO or
			PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
			PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
	val speed: Float = if (state == PlaybackStateCompat.STATE_PLAYING) 1f else 0f

	return PlaybackStateCompat
		.Builder()
		.setActions(actions)
		.setState(state, positionMs, speed, SystemClock.elapsedRealtime())
		.build()
}

private fun loadFailed(): MediaException =
	MediaException(
		MediaError
			.Builder()
			.setType(MediaError.ERROR_TYPE_LOAD_FAILED)
			.setReason(MediaError.ERROR_REASON_INVALID_REQUEST)
			.build(),
	)
