// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.plugins.cast

import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.MuteChange
import tv.nomercy.player.core.events.VolumeChange
import kotlin.math.roundToInt

private const val FULL_VOLUME: Double = 100.0

/**
 * The volume of a cast, both ways. A change on the television is told as the
 * player's own volume and mute event, and is not sent back to it.
 */
internal class CastSound(
	private val player: ComposedPlayer,
	private val session: CastSession,
	private val launch: (suspend () -> Unit) -> Unit,
) {
	private var level: Int? = null
	private var muted: Boolean? = null

	// True while the television's change is being told, so it is not sent back.
	private var mirroring: Boolean = false

	fun reset() {
		level = null
		muted = null
	}

	fun heard(settings: CastReceiverSettings) {
		settings.volume?.let { (it * FULL_VOLUME).roundToInt() }?.takeIf { it != level }?.let {
			level = it
			tell { player.emit(CoreEvents.Volume, VolumeChange(it)) }
		}
		settings.muted?.takeIf { it != muted }?.let {
			muted = it
			tell { player.emit(CoreEvents.Mute, MuteChange(it)) }
		}
	}

	fun volumeChanged(change: VolumeChange) {
		if (!mirroring) launch { session.setVolume(change.level / FULL_VOLUME) }
	}

	fun muteChanged(change: MuteChange) {
		if (!mirroring) launch { session.setMuted(change.muted) }
	}

	private fun tell(event: () -> Unit) {
		mirroring = true
		try {
			event()
		} finally {
			mirroring = false
		}
	}
}
