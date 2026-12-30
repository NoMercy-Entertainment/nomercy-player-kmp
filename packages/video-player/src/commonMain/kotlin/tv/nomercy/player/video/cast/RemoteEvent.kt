// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.cast

import tv.nomercy.player.core.plugins.cast.RemotePlayerState
import tv.nomercy.player.core.plugins.cast.RemotePlaylist
import tv.nomercy.player.core.plugins.cast.RemoteEvent as Frame

// A type alias cannot expose nested classifiers such as RemoteEvent.State.
@Deprecated("Use tv.nomercy.player.core.plugins.cast.RemoteEvent")
public sealed interface RemoteEvent {
	public data class State(
		val state: RemotePlayerState,
	) : RemoteEvent

	public data class Transport(
		val transport: String,
	) : RemoteEvent

	public data class Playlist(
		val playlist: RemotePlaylist,
	) : RemoteEvent

	public data class Track(
		val audioTrackId: String?,
		val subtitleTrackId: String?,
	) : RemoteEvent

	public data class Device(
		val action: String,
	) : RemoteEvent

	public data class Failure(
		val reason: String,
	) : RemoteEvent

	public data class Unknown(
		val name: String,
	) : RemoteEvent
}

internal fun Frame.toReceiverEvent(): RemoteEvent =
	when (this) {
		is Frame.State -> RemoteEvent.State(state)
		is Frame.Transport -> RemoteEvent.Transport(transport)
		is Frame.Playlist -> RemoteEvent.Playlist(playlist)
		is Frame.Track -> RemoteEvent.Track(audioTrackId, subtitleTrackId)
		is Frame.Device -> RemoteEvent.Device(action)
		is Frame.Failure -> RemoteEvent.Failure(reason)
		is Frame.Unknown -> RemoteEvent.Unknown(name)
	}
