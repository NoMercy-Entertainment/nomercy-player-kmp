// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui

import androidx.media3.common.C
import androidx.media3.common.Player

// An Amlogic decoder made for a SurfaceView plays at 0.6 speed on a texture, and a seek keeps it.
// Turning the video track off releases the decoder; turning it on makes one for the new surface.
internal fun renewVideoDecoder(player: Player) {
	if (!player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) return
	player.addListener(VideoTrackReturn(player))
	player.disableVideoTrack(true)
}

// The track waits for the new surface: a decoder made without one has the same fault.
private class VideoTrackReturn(
	private val target: Player,
) : Player.Listener {
	override fun onEvents(
		player: Player,
		events: Player.Events,
	) {
		val released = !target.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
		if (!released || target.surfaceSize.width <= 0) return
		target.removeListener(this)
		target.disableVideoTrack(false)
	}
}

private fun Player.disableVideoTrack(disabled: Boolean) {
	trackSelectionParameters =
		trackSelectionParameters
			.buildUpon()
			.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disabled)
			.build()
}
