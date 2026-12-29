// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video

import tv.nomercy.player.core.controllers.PlayerContext
import tv.nomercy.player.core.ports.VideoBackend
import tv.nomercy.player.video.item.VideoPlaylistItem

// Whether a live stream plays, and the event when that changes.
//
// An open playlist is not enough: a film the server is still making has one too.
internal class LiveSignal(
	private val context: PlayerContext,
) {
	private var told: Boolean = false

	fun value(): Boolean {
		val open: Boolean = (context.backend as? VideoBackend)?.isLive() == true
		val length: Double = (context.engineItem as? VideoPlaylistItem)?.durationSeconds ?: 0.0

		return open && length <= 0.0 && !context.playsRequestedSource
	}

	fun refresh() {
		val live: Boolean = value()
		if (live == told) return

		told = live
		context.emit(VideoEvents.Live, LiveChange(live))
	}
}
