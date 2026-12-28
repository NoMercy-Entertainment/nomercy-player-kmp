// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import tv.nomercy.player.core.device.EngineSound

/** The way of music from the decoder to the output: 24 bits for a file that can keep them, else 16. */
@OptIn(UnstableApi::class)
internal fun musicSink(
	context: Context,
	builder: DefaultAudioSink.Builder,
	processor: BiquadEqAudioProcessor,
	sound: EngineSound,
): AudioSink {
	val tracks = AudioTrackAudioOutputProvider.Builder(context).build()
	val outputs =
		BitPerfectOutputProvider(tracks, sound) { floats, track ->
			processor.watch(floats, track.sampleRate, track.channelCount)
		}
	val sink: AudioSink = builder.setEnableFloatOutput(true).setAudioOutputProvider(outputs).build()
	return HighResolutionSink(sink, sound)
}
