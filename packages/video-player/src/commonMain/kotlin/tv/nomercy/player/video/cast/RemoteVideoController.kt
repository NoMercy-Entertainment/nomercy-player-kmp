// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tv.nomercy.player.core.plugins.cast.CastErrorCodes
import tv.nomercy.player.core.plugins.cast.CastException
import tv.nomercy.player.core.plugins.cast.CastFailureListeners
import tv.nomercy.player.core.plugins.cast.EVENT_UNREADABLE
import tv.nomercy.player.core.plugins.cast.RemotePlaybackState
import tv.nomercy.player.core.plugins.cast.RemotePlayerState
import tv.nomercy.player.core.plugins.cast.RemoteQualityLevel
import kotlin.time.Duration.Companion.seconds

// Whether this phone is talking to a television, and how far it has got.
public enum class RemoteStatus {
	DISCONNECTED,
	CONNECTING,
	CONNECTED,
}

// The television, as one object a chrome can read and drive.
//
// It holds what the set last said and forwards what the viewer asks for, and
// those are two directions rather than one loop: the phone is not the only thing
// that can move this session. Another remote, or someone standing at the set,
// changes it too — so the state here follows the television rather than the last
// button pressed here.
//
// Units are converted at this boundary and nowhere else. The player counts in
// seconds and volume out of a hundred; the television counts in milliseconds and
// volume out of one. Both conversions live here so neither side has to know the
// other exists.
public open class RemoteVideoController(
	private val client: VideoTvControlClient,
	private val scope: CoroutineScope,
) {
	private val currentState = MutableStateFlow<RemotePlayerState?>(null)

	public val state: StateFlow<RemotePlayerState?> = currentState.asStateFlow()

	private val currentStatus = MutableStateFlow(RemoteStatus.DISCONNECTED)

	public val status: StateFlow<RemoteStatus> = currentStatus.asStateFlow()

	private var subscription: Job? = null
	private var connectionId: Long = 0
	private val failures = CastFailureListeners()
	internal var onLost: (() -> Unit)? = null


	// Hear what goes wrong on the way to the set. The returned function stops listening.
	public open fun observeFailures(listener: (CastException) -> Unit): () -> Unit = failures.observe(listener)

	// Ask first, then listen.
	//
	// A phone joining a session already in progress would otherwise show nothing
	// until the set next changed something — which, on a paused film, is however
	// long the viewer stays paused.
	@Suppress("TooGenericExceptionCaught")
	public open suspend fun connect() {
		val id = ++connectionId
		subscription?.cancel()
		subscription = null
		currentStatus.value = RemoteStatus.CONNECTING
		try {
			val session = client.getSession()
			if (id != connectionId) return
			currentState.value = session
		} catch (failure: Throwable) {
			if (id == connectionId) currentStatus.value = RemoteStatus.DISCONNECTED
			throw failure
		}
		currentStatus.value = RemoteStatus.CONNECTED

		subscription =
			scope.launch {
				try {
					client.events().collect(::apply)
				} catch (cancelled: CancellationException) {
					throw cancelled
				} catch (lost: Exception) {
					if (id == connectionId) {
						failures.report(CastException(CastErrorCodes.SESSION_LOST, "cast-stream-lost", lost))
					}
				} finally {
					if (id == connectionId) lostConnection()
				}
			}
	}

	private fun lostConnection() {
		disconnect()
		onLost?.invoke()
	}

	public open fun disconnect() {
		++connectionId
		subscription?.cancel()
		subscription = null
		currentStatus.value = RemoteStatus.DISCONNECTED
	}

	// What the set said, folded into what is known.
	//
	// A transport frame carries only the new playback state, and a naive reader
	// would either ignore it or throw the rest of the session away. Neither is
	// right: the film is still the film, and the pause button has to go down
	// now rather than when the next full state arrives.
	protected open fun apply(event: RemoteEvent) {
		when (event) {
			is RemoteEvent.State -> currentState.value = event.state

			is RemoteEvent.Transport ->
				currentState.value =
					currentState.value?.copy(
						playbackState = playbackStateOf(event.transport) ?: return,
					)

			is RemoteEvent.Track ->
				currentState.value =
					currentState.value?.let { known ->
						known.copy(
							audioTrackId = event.audioTrackId ?: known.audioTrackId,
							subtitleTrackId = event.subtitleTrackId ?: known.subtitleTrackId,
							subtitleEnabled = event.subtitleTrackId != null,
						)
					}

			is RemoteEvent.Playlist -> currentState.value = currentState.value?.withPlaylist(event.playlist)

			// The set saying it is done with us — switched off, switched input,
			// or another phone took it. Carrying on would leave a chrome
			// offering control of something that stopped listening.
			is RemoteEvent.Device -> if (event.action == DISCONNECTED) lostConnection()

			// Passed up to whoever listens; a failure does not by itself mean the session ended.
			is RemoteEvent.Failure -> failures.report(failureOf(event.reason))

			is RemoteEvent.Unknown -> Unit
		}
	}

	// Tell the set what to play, and where in it to start.
	//
	// The wire has no start-position field, so the position is a seek after the
	// set accepted the url rather than part of the launch. Only when there is
	// one: seeking to zero on a fresh launch is a round trip that asks a
	// television to go where it already is.
	//
	// This existed on the client, was implemented against the real endpoint,
	// was faked for the tests, and nothing called it: startCast took a url and
	// dropped it, so beginning a cast connected to the set and never told it
	// what to show.
	public open suspend fun launch(
		url: String,
		positionSeconds: Double = 0.0,
	): Boolean {
		val accepted: Boolean = client.launch(url)

		if (accepted && positionSeconds > 0.0) seek(positionSeconds)

		return accepted
	}

	public open suspend fun play() {
		client.play()
	}

	public open suspend fun pause() {
		client.pause()
	}

	public open suspend fun stop() {
		client.stop()
	}

	public open suspend fun next() {
		client.next()
	}

	public open suspend fun previous() {
		client.previous()
	}

	// Seconds in, milliseconds out. The one place that conversion happens.
	public open suspend fun seek(seconds: Double) {
		client.seek(if (seconds.isFinite()) seconds.seconds.inWholeMilliseconds else 0L)
	}

	// Out of a hundred in, out of one out — the player's scale and the
	// television's respectively, and neither of them has to learn the other's.
	public open suspend fun setPlaylistActive(index: Int) {
		client.setPlaylistActive(index)
	}

	// What the set plays it with, as its own object.
	//
	// Split out for the same reason the client's interfaces are: a transport bar
	// takes the controller and a settings menu takes this, and neither can reach
	// what the other owns.
	public open val presentation: RemotePresentation = RemotePresentation(client)

	// The set's own reason is a refusal; a frame this build could not read is its own kind.
	private fun failureOf(reason: String): CastException =
		CastException(
			if (reason == EVENT_UNREADABLE) CastErrorCodes.UNREADABLE else CastErrorCodes.REFUSED,
			reason,
		)

	private companion object {
		const val DISCONNECTED = "disconnected"

		// Kotlin exposes this constant as a public JVM field even on a private companion.
		const val MILLIS_PER_SECOND = 1_000.0
	}
}

private fun playbackStateOf(transport: String): RemotePlaybackState? =
	RemotePlaybackState.entries.firstOrNull { it.name.lowercase() == transport }

private fun RemotePlayerState.withPlaylist(playlist: RemotePlaylist): RemotePlayerState {
	val selected = playlist.items.getOrNull(playlist.activeIndex)
	val changed = selected?.id != itemId
	val kind = RemoteItemKind.entries.firstOrNull { it.name.equals(selected?.kind, ignoreCase = true) }
	return copy(
		playlistActiveIndex = playlist.activeIndex,
		playlistLength = playlist.items.size,
		itemId = selected?.id.orEmpty(),
		itemTitle = selected?.title.orEmpty(),
		itemKind = kind ?: RemoteItemKind.NONE,
		positionMs = if (changed) 0 else positionMs,
		durationMs = if (changed) selected?.durationMs ?: 0 else durationMs,
	)
}

// Volume, tracks and quality on the television.
//
// The volume conversion lives here rather than at the client: the player counts
// out of a hundred and the set out of one, and a chrome should be able to hand
// over the number its slider already has.
public open class RemotePresentation(
	private val client: VideoTvPresentation,
) {
	public open suspend fun setVolumePercent(percent: Int) {
		client.setVolume(level = percent.coerceIn(0, FULL_PERCENT) / FULL_PERCENT.toDouble())
	}

	public open suspend fun setMuted(muted: Boolean) {
		client.setVolume(muted = muted)
	}

	public open suspend fun setAudioTrack(trackId: String) {
		client.setAudioTrack(trackId)
	}

	// Null turns them off, which is not the same as an empty id.
	public open suspend fun setSubtitleTrack(trackId: String?) {
		client.setSubtitleTrack(trackId)
	}

	public open suspend fun setQuality(level: RemoteQualityLevel) {
		client.setQuality(level)
	}
}

private const val FULL_PERCENT = 100
