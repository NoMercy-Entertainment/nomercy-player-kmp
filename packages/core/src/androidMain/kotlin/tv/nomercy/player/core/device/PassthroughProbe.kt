// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import android.media.AudioFormat

// The question put to the audio route about one encoding, as plain values so it
// can be recorded and faked. A route answers per format, so the probe carries a
// sample rate and a channel mask like Media3's own sink probe does.
internal data class PassthroughProbe(
	val encoding: Int,
	val sampleRate: Int,
	val channelMask: Int,
)

private const val PROBE_SAMPLE_RATE: Int = 48_000

// Lossless and object-based encodings carry up to 7.1; the lossy ones top out at 5.1.
private fun probeMaskFor(encoding: Int): Int =
	when (encoding) {
		AudioFormat.ENCODING_DOLBY_TRUEHD,
		AudioFormat.ENCODING_DTS_HD,
		AudioFormat.ENCODING_E_AC3_JOC,
		-> AudioFormat.CHANNEL_OUT_7POINT1_SURROUND
		else -> AudioFormat.CHANNEL_OUT_5POINT1
	}

internal fun passthroughAccepted(
	encoding: Int,
	probe: (PassthroughProbe) -> Boolean,
): Boolean = probe(PassthroughProbe(encoding, PROBE_SAMPLE_RATE, probeMaskFor(encoding)))

internal fun PassthroughProbe.toAudioFormat(): AudioFormat =
	AudioFormat
		.Builder()
		.setEncoding(encoding)
		.setSampleRate(sampleRate)
		.setChannelMask(channelMask)
		.build()
