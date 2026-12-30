// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutput
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import tv.nomercy.player.core.device.EngineSound
import java.nio.ByteBuffer

/** `DefaultAudioSink` turns the volume of every new track up over this time, and cannot be told not to. */
private const val FADE_IN_US = 20_000L

/** Builds each track in the exact format of the file, before the system is asked not to mix it. */
@OptIn(UnstableApi::class)
internal class BitPerfectOutputProvider(
	private val tracks: AudioTrackAudioOutputProvider,
	private val sound: EngineSound,
	private val onFloats: (ByteBuffer, AudioTrack) -> Unit,
) : ForwardingAudioOutputProvider(tracks) {
	// The sink sends floats only for a 24-bit file to an output that takes 24 bits. Its own config
	// must keep saying float: it reads its samples by that when it fades a new track in.
	override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
		val isPcm24: Boolean = config.encoding == C.ENCODING_PCM_FLOAT
		val output = tracks.getAudioOutput(if (isPcm24) config.toPcm24() else config)
		val track: AudioTrack = output.audioTrack
		sound.built(track)
		return if (isPcm24) {
			Pcm24Output(output, track, sound) { floats -> onFloats(floats, track) }
		} else {
			WatchedOutput(output, track, sound)
		}
	}

	private fun AudioOutputProvider.OutputConfig.toPcm24(): AudioOutputProvider.OutputConfig =
		buildUpon()
			.setEncoding(C.ENCODING_PCM_24BIT)
			.setBufferSize(bufferSize / Float.SIZE_BYTES * PCM_24_BYTES)
			.build()
}

/** Tells when the track moves to another device and when it is gone. */
@OptIn(UnstableApi::class)
private open class WatchedOutput(
	output: AudioOutput,
	private val track: AudioTrack,
	private val sound: EngineSound,
) : ForwardingAudioOutput(output) {
	private val routing =
		AudioRouting.OnRoutingChangedListener {
			sound.judgeAgain()
			sound.routeChanged()
		}

	init {
		track.addOnRoutingChangedListener(routing, Handler(Looper.getMainLooper()))
	}

	/** The sink asks for this all the time while it plays. */
	override fun getPositionUs(): Long {
		val position: Long = super.getPositionUs()
		if (position >= FADE_IN_US) sound.fadedIn()
		return position
	}

	override fun release() {
		track.removeOnRoutingChangedListener(routing)
		sound.released(track)
		super.release()
	}
}

/** Takes the floats of the sink and writes the 24-bit samples they came from. */
@OptIn(UnstableApi::class)
private class Pcm24Output(
	output: AudioOutput,
	track: AudioTrack,
	sound: EngineSound,
	private val onFloats: (ByteBuffer) -> Unit,
) : WatchedOutput(output, track, sound) {
	private var waiting: ByteBuffer? = null

	override fun write(
		buffer: ByteBuffer,
		encodedAccessUnitCount: Int,
		presentationTimeUs: Long,
	): Boolean {
		val samples: ByteBuffer =
			waiting ?: buffer.floatsToPcm24().also {
				waiting = it
				onFloats(buffer)
			}
		val before: Int = samples.remaining()
		val isTaken: Boolean = super.write(samples, encodedAccessUnitCount, presentationTimeUs)
		val taken: Int = (before - samples.remaining()) / PCM_24_BYTES
		buffer.position(buffer.position() + taken * Float.SIZE_BYTES)
		if (isTaken) waiting = null
		return isTaken
	}

	override fun flush() {
		waiting = null
		super.flush()
	}
}
