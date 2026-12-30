// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink

// Refuses a stereo or mono bitstream so the renderer decodes it to PCM.
// Passthrough adds nothing at two channels and breaks on a plain-ARC soundbar.
@OptIn(UnstableApi::class)
internal class StereoBitstreamDecodingSink(
	sink: AudioSink,
	private val route: PassthroughRoute = PassthroughRoute(),
) : ForwardingAudioSink(sink) {
	private fun decode(format: Format): Boolean =
		isStereoBitstream(format) || (route.refused && format.sampleMimeType != MimeTypes.AUDIO_RAW)

	override fun supportsFormat(format: Format): Boolean = !decode(format) && super.supportsFormat(format)

	override fun getFormatSupport(format: Format): Int =
		if (decode(format)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(format)

	internal companion object {
		val ENCODED: Set<String> =
			setOf(
				MimeTypes.AUDIO_AC3,
				MimeTypes.AUDIO_E_AC3,
				MimeTypes.AUDIO_DTS,
				MimeTypes.AUDIO_AC4,
			)

		fun isStereoBitstream(format: Format): Boolean = format.sampleMimeType in ENCODED && format.channelCount in 1..2
	}
}

internal class PassthroughRoute {
	@Volatile var refused: Boolean = false
		private set

	fun refuse(): Boolean {
		if (refused) return false
		refused = true
		return true
	}

	fun changed() {
		refused = false
	}
}
