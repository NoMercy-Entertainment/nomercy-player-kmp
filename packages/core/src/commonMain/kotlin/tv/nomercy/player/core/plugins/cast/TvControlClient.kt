// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import kotlinx.coroutines.flow.Flow

public interface TvTransport {
	public suspend fun play()

	public suspend fun pause()

	public suspend fun stop()

	public suspend fun next()

	public suspend fun previous()

	// Milliseconds, which is the television's unit. The player counts in seconds
	// and the conversion happens once above this.
	public suspend fun seek(positionMs: Long)
}

public interface TvPresentation {
	// Any of the three may be null, meaning unchanged. A mute button should not
	// have to know the current level in order to press itself.
	public suspend fun setVolume(
		level: Double? = null,
		delta: Double? = null,
		muted: Boolean? = null,
	)

	public suspend fun setAudioTrack(trackId: String)
}

// Starting, inspecting and following a session on the television.
public interface TvSession<out Event> {
	// The unauthenticated handshake. Answers what the set is and what it can do
	// before any credential is offered, which is how a picker can list a
	// television it has never talked to.
	public suspend fun getServer(): RemoteServer

	public suspend fun getSession(): RemotePlayerState

	public suspend fun launch(
		url: String,
		autoplay: Boolean = true,
		source: String = CAST_SOURCE,
	): Boolean

	public suspend fun getPlaylist(): RemotePlaylist

	public suspend fun setPlaylistActive(index: Int)

	public fun events(): Flow<Event>
}

public interface TvControlClient :
	TvTransport,
	TvPresentation,
	TvSession<RemoteEvent>

// What the television is told this session came from. It shows the source in
// its own interface, so "cast" is a word a viewer sees rather than a protocol
// detail.
public const val CAST_SOURCE: String = "cast"
