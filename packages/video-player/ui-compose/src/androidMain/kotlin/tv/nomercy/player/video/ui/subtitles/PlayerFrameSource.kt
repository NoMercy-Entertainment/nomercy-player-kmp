// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.video.NMVideoPlayer

/**
 * The [player]'s decoded frames as the clock of an [AssSubtitleLayer]: hand it [current] as `frames`
 * and [positionMs] as the position. A seek or a new item starts a new [current].
 */
public class PlayerFrameSource internal constructor(
	private val player: NMVideoPlayer,
	private val displayLead: () -> Long,
	private val nowNs: () -> Long,
) {
	public constructor(player: NMVideoPlayer, context: Context) :
		this(player, displayLeadProvider(context.applicationContext), System::nanoTime)

	private var decoder by mutableStateOf(newDecoder())

	/** Compose state, so a layer reading it follows the next timeline. */
	public val current: AssFrameCatchUp get() = decoder

	init {
		player.on(CoreEvents.Seek) { reset() }
		player.on(CoreEvents.Item) { reset() }
		player.onFrameAnnounced { ptsSeconds, releaseNs ->
			decoder.announce(ptsSeconds, releaseNs)
		}
	}

	public fun positionMs(): Long = subtitleTimeMillis(player.presentedTime())

	private fun newDecoder() = DecoderFrames(displayLead(), nowNs)

	private fun reset() {
		val old = decoder
		decoder = newDecoder()
		old.retire()
	}
}
