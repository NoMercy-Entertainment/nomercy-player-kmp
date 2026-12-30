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
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import tv.nomercy.player.core.device.StereoOutput
import tv.nomercy.player.core.device.UsbConverterAudio
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [UsbConverterAudio::class, StereoOutput::class])
class RestAudioClockAndroidTest : StudioSinkRig() {
	private val blockUs = FRAMES * C.MICROS_PER_SECOND / STUDIO_RATE
	private val frameUs = C.MICROS_PER_SECOND / STUDIO_RATE

	private fun position(): Long = sink.getCurrentPositionUs(false)

	private fun drainBlock() {
		play(studioSamples(FRAMES))
		assertTrue(inRealTime(ShadowSystemClock::advanceBy) { position() >= blockUs - frameUs })
		assertTrue(position() in (blockUs - frameUs)..(blockUs + frameUs))
	}

	// sound/clock-underrun
	@Test
	@Config(shadows = [PacedAudioTrack::class])
	fun theClockStopsAtTheLastFrameWhenTheOutputRunsDry() {
		open(fileBitDepth = 24)
		drainBlock()
		ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
		assertTrue(position() in (blockUs - frameUs)..(blockUs + frameUs))
	}

	// sound/clock-reset
	@Test
	@Config(shadows = [PacedAudioTrack::class])
	fun theClockContinuesFromTheOldPositionAfterFlushingTheOutput() {
		open(fileBitDepth = 24)
		drainBlock()
		val before = position()
		sink.flush()
		play(studioSamples(FRAMES, seed = 2))
		assertTrue(position() in (before - frameUs)..(before + blockUs + frameUs))
		val end = 2 * blockUs
		assertTrue(inRealTime(ShadowSystemClock::advanceBy) { position() >= end - frameUs })
		assertTrue(position() <= end + frameUs)
	}

	// sound/speed-reset
	@Test
	fun returningToNormalSpeedRestoresTheOriginalSamples() {
		open(fileBitDepth = 24)
		sink.playbackParameters = PlaybackParameters(1.5f)
		play(studioSamples(FRAMES))
		assertEquals(SHORTENED, written.tracks.single().format)
		sink.playbackParameters = PlaybackParameters.DEFAULT
		val original = studioSamples(FRAMES, seed = 2)
		play(original)
		assertStudioSamples(original, written.tracks.last())
	}

	// sound/format-reset
	@Test
	fun resettingWithANewFormatAndSpeedKeepsTheNextSongAudible() {
		open(fileBitDepth = 24)
		play(studioSamples(FRAMES))
		assertEquals(STUDIO, written.tracks.single().format)
		sink.reset()
		sink.playbackParameters = PlaybackParameters(1.5f)
		open(fileBitDepth = 16, encoding = C.ENCODING_PCM_16BIT)
		val samples = studioSamples(FRAMES * 2, seed = 2)
		val signal = ByteBuffer.allocateDirect(samples.size * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
		samples.forEach { signal.putShort((it shr 8).toShort()) }
		signal.flip()
		play(signal, Short.SIZE_BYTES)
		val next = written.tracks.last()
		assertEquals(SHORTENED, next.format)
		assertTrue(next.bytes.any { it.toInt() != 0 })
		assertEquals(1.5f, sink.playbackParameters.speed)
	}

	// sound/output-retry
	@Test
	fun aRefusedLargeBufferPlaysTheSameSamplesWithASmallerAllocation() {
		val requested = 2_000_000
		val tracks = AudioTrackAudioOutputProvider.Builder(context).build()
		val outputs = BitPerfectOutputProvider(tracks, sound) { _, _ -> }
		val allocations = mutableListOf<Int>()
		val limited =
			object : ForwardingAudioOutputProvider(outputs) {
				override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
					allocations += config.bufferSize
					if (config.bufferSize >= requested) throw AudioOutputProvider.InitializationException()
					return super.getAudioOutput(config)
				}
			}
		val builder = DefaultAudioSink.Builder(context).setEnableFloatOutput(true).setAudioOutputProvider(limited)
		sink = HighResolutionSink(builder.build(), sound)
		open(fileBitDepth = 24, bufferBytes = requested)
		val samples = studioSamples(FRAMES)
		play(samples)
		assertTrue(allocations.first() >= requested && allocations.last() in 1 until requested)
		assertStudioSamples(samples, written.tracks.single())
	}
}
