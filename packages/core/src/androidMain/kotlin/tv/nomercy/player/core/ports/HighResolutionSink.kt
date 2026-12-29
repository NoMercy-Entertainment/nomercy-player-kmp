// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import tv.nomercy.player.core.device.EngineSound
import tv.nomercy.player.core.device.pcmFormatOf
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Gives a sink with float output 16-bit samples, except for a file that can go out in 24 bits. */
@OptIn(UnstableApi::class)
internal class HighResolutionSink(
	sink: AudioSink,
	private val sound: EngineSound,
) : ForwardingAudioSink(sink) {
	private class Asked(
		val format: Format,
		val bufferSize: Int,
		val channels: IntArray?,
	)

	private val shortener = ToInt16PcmAudioProcessor()
	private var asked: Asked? = null
	private var isHighResolution: Boolean = false

	/** What the renderer offers until the sink took all of it, and what the sink gets in its place. */
	private var offered: ByteBuffer? = null
	private var given: ByteBuffer? = null

	// "Directly" would make the renderer ask every decoder for floats, also for a lossy file.
	override fun getFormatSupport(format: Format): Int {
		val support: Int = super.getFormatSupport(format)
		val isFloat: Boolean = format.pcmEncoding == C.ENCODING_PCM_FLOAT
		val isDirect: Boolean = support == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
		return if (isFloat && isDirect) AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING else support
	}

	override fun configure(
		inputFormat: Format,
		specifiedBufferSize: Int,
		outputChannels: IntArray?,
	) {
		asked = Asked(inputFormat, specifiedBufferSize, outputChannels)
		sound.decoded(pcmFormatOf(inputFormat.pcmEncoding, inputFormat.sampleRate, inputFormat.channelCount))
		configureFor(inputFormat, specifiedBufferSize, outputChannels)
	}

	private fun configureFor(
		format: Format,
		bufferSize: Int,
		channels: IntArray?,
	) {
		isHighResolution = sound.isHighResolution
		if (isShortened(format)) {
			shortener.configure(AudioProcessor.AudioFormat(format))
			shortener.flush(AudioProcessor.StreamMetadata.DEFAULT)
			super.configure(format.buildUpon().setPcmEncoding(C.ENCODING_PCM_16BIT).build(), bufferSize, channels)
		} else {
			super.configure(format, bufferSize, channels)
		}
	}

	private fun isShortened(format: Format): Boolean =
		!isHighResolution && Util.isEncodingHighResolutionPcm(format.pcmEncoding)

	override fun handleBuffer(
		buffer: ByteBuffer,
		presentationTimeUs: Long,
		encodedAccessUnitCount: Int,
	): Boolean {
		val samples: ByteBuffer = given?.takeIf { offered === buffer } ?: prepare(buffer)
		val isTaken: Boolean = super.handleBuffer(samples, presentationTimeUs, encodedAccessUnitCount)
		if (isTaken) {
			buffer.position(buffer.limit())
			forgetBuffer()
		}
		return isTaken
	}

	private fun prepare(buffer: ByteBuffer): ByteBuffer {
		val format: Format? = asked?.format
		val isDecodedToFloats: Boolean = isHighResolution && format?.pcmEncoding == C.ENCODING_PCM_FLOAT
		if (isDecodedToFloats && !buffer.holdsPcm24()) sound.foundInexactValue()
		if (sound.isHighResolution != isHighResolution) changePath()
		offered = buffer
		return (if (format != null && isShortened(format)) shorten(buffer) else buffer).also { given = it }
	}

	/** In the middle of a song: nothing may be trimmed from its start again. */
	private fun changePath() {
		val current: Asked = asked ?: return
		val format: Format =
			current.format
				.buildUpon()
				.setEncoderDelay(0)
				.build()
		try {
			configureFor(format, current.bufferSize, current.channels)
		} catch (refused: AudioSink.ConfigurationException) {
			throw IllegalStateException("The sink refused a format it plays already", refused)
		}
	}

	private fun shorten(buffer: ByteBuffer): ByteBuffer {
		shortener.queueInput(buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN))
		return shortener.output
	}

	private fun forgetBuffer() {
		offered = null
		given = null
	}

	override fun setVolume(volume: Float) {
		sound.volume(volume)
		super.setVolume(volume)
	}

	override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
		sound.normalSpeed(playbackParameters == PlaybackParameters.DEFAULT)
		super.setPlaybackParameters(playbackParameters)
	}

	override fun flush() {
		forgetBuffer()
		super.flush()
	}

	override fun reset() {
		forgetBuffer()
		super.reset()
	}
}
