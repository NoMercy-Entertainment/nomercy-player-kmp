// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import tv.nomercy.player.core.ports.AudioCapabilitiesSource

/** A receiver that takes these formats up to 5.1. */
@OptIn(UnstableApi::class)
internal class SurroundReceiver(
	private val mimes: Set<String> = setOf(MimeTypes.AUDIO_E_AC3),
) : AudioCapabilitiesSource {
	override fun supportsEncoding(encoding: Int): Boolean = false

	override fun maxChannelCount(): Int = 6

	override fun takesUntouched(format: Format): Boolean = format.sampleMimeType in mimes && format.channelCount <= 6

	override fun listen(onChanged: () -> Unit) = Unit

	override fun stopListening() = Unit
}
