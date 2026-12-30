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
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowSystemClock
import tv.nomercy.player.core.device.BitPerfectReason
import tv.nomercy.player.core.device.BitPerfectSession
import tv.nomercy.player.core.device.EngineSound
import tv.nomercy.player.core.device.PcmFormat
import tv.nomercy.player.core.device.StereoOutput
import tv.nomercy.player.core.device.UsbConverterAudio
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PCM_24_FULL_SCALE = 8_388_608f
private const val MOST_OFFERS = 1_000

/** The sink of the music engine, with the real one of Media3 inside, at a converter that takes 24 bits. */
@OptIn(UnstableApi::class)
abstract class StudioSinkRig {
	protected val context: Context = ApplicationProvider.getApplicationContext()
	internal val session = BitPerfectSession(context) { throw it }
	protected val equalizer = BiquadEqAudioProcessor()
	internal val sound: EngineSound =
		session.newEngine(equalizer::changesSound).also { equalizer.onChangesSound = it::judgeAgain }
	protected var sink: AudioSink = musicSink(context, DefaultAudioSink.Builder(context), equalizer, sound)
	internal val written = WrittenSound()
	protected var offeredFrames: Long = 0
		private set

	protected companion object {
		const val FRAMES = 4_096
		internal val STUDIO = PcmFormat(bitDepth = 24, sampleRateHz = STUDIO_RATE, channels = 2)
		internal val SHORTENED = STUDIO.copy(bitDepth = 16)
	}

	@BeforeTest
	fun listen(): Unit = ShadowAudioTrack.addAudioDataListener(written)

	@AfterTest
	fun forget() {
		sink.reset()
		session.release()
		ShadowAudioTrack.resetTest()
	}

	protected fun open(
		fileBitDepth: Int?,
		encoding: Int = C.ENCODING_PCM_FLOAT,
		bufferBytes: Int = 0,
	) {
		session.heard(sound)
		sound.file(fileBitDepth)
		sink.configure(
			Format
				.Builder()
				.setSampleMimeType(MimeTypes.AUDIO_RAW)
				.setPcmEncoding(encoding)
				.setSampleRate(STUDIO_RATE)
				.setChannelCount(2)
				.build(),
			bufferBytes,
			null,
		)
		sink.play()
	}

	protected fun floats(samples: IntArray): ByteBuffer {
		val buffer: ByteBuffer = ByteBuffer.allocateDirect(samples.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
		samples.forEach { sample -> buffer.putFloat(sample / PCM_24_FULL_SCALE) }
		buffer.flip()
		return buffer
	}

	/** Offers the same buffer until all of it is taken, as the renderer does. */
	protected fun play(
		buffer: ByteBuffer,
		sampleBytes: Int = Float.SIZE_BYTES,
	) {
		val frames: Int = buffer.remaining() / (2 * sampleBytes)
		val startUs: Long = offeredFrames * C.MICROS_PER_SECOND / STUDIO_RATE
		val isTaken: Boolean =
			(1..MOST_OFFERS).any {
				ShadowSystemClock.advanceBy(Duration.ofMillis(10))
				sink.handleBuffer(buffer, startUs, 1)
			}
		assertTrue(isTaken, "the sink never took the buffer")
		assertEquals(0, buffer.remaining())
		offeredFrames += frames
	}

	protected fun play(samples: IntArray): Unit = play(floats(samples))

	internal fun assertStudioSamples(
		expected: IntArray,
		track: WrittenSound.Track,
	) {
		val faded: Int = FADED_FRAMES * 2 * PCM_24_BYTES
		assertEquals(STUDIO, track.format)
		assertEquals(expected.size * PCM_24_BYTES, track.bytes.size)
		assertContentEquals(expected.toPcm24().drop(faded), track.bytes.drop(faded))
	}
}

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [UsbConverterAudio::class, StereoOutput::class])
class HighResolutionSinkTest : StudioSinkRig() {
	@Test
	fun aStudioFileArrivesSampleForSampleInItsOwn24Bits() {
		val first: IntArray = studioSamples(FRAMES)
		val second: IntArray = studioSamples(FRAMES, seed = 2)
		open(fileBitDepth = 24)
		play(first)
		play(second)

		assertStudioSamples(first + second, written.tracks.single())
		activeAtUs()
	}

	/** Plays on until the claim is made, and tells the position of that moment. */
	private fun activeAtUs(): Long {
		var position = 0L
		val isActive: Boolean =
			inRealTime(ShadowSystemClock::advanceBy) {
				position = sink.getCurrentPositionUs(false)
				session.state.value.isActive
			}
		assertTrue(isActive, "still ${session.state.value} at $position")
		return position
	}

	@Test
	@Config(shadows = [PacedAudioTrack::class])
	fun theClaimWaitsForTheEndOfTheFadeAtTheStartAndAfterASeek() {
		open(fileBitDepth = 24)
		repeat(2) {
			val startUs: Long = offeredFrames * C.MICROS_PER_SECOND / STUDIO_RATE
			play(studioSamples(FRAMES))
			assertEquals(BitPerfectReason.FADE_IN, session.state.value.reason)
			assertTrue(activeAtUs() - startUs >= 20_000, "20 ms are faded in")
			sink.flush()
		}
	}

	@Test
	@Config(shadows = [NearlyFullAudioTrack::class])
	fun aBufferThatIsTakenInPartsArrivesOnceAndWhole() {
		val first: IntArray = studioSamples(FRAMES)
		val second: IntArray = studioSamples(FRAMES, seed = 2)
		open(fileBitDepth = 24)
		play(first)
		play(second)
		// The sink says yes when it holds the last part, before the output took that.
		repeat(MOST_OFFERS) { sink.playToEndOfStream() }

		assertStudioSamples(first + second, written.tracks.single())
	}

	@Test
	@Config(shadows = [NearlyFullAudioTrack::class])
	fun theSpectrumSeesEachSampleOnceWhenABufferIsTakenInParts() {
		var watched = 0
		val outputs =
			BitPerfectOutputProvider(AudioTrackAudioOutputProvider.Builder(context).build(), sound) { floats, _ ->
				watched += floats.remaining() / Float.SIZE_BYTES
			}
		sink =
			DefaultAudioSink
				.Builder(context)
				.setEnableFloatOutput(true)
				.setAudioOutputProvider(outputs)
				.build()
		val samples: IntArray = studioSamples(FRAMES)
		open(fileBitDepth = 24)

		play(samples)
		// The sink says yes when it holds the last part, before the output took that.
		repeat(MOST_OFFERS) { sink.playToEndOfStream() }

		assertEquals(
			samples.size * PCM_24_BYTES,
			written.tracks
				.single()
				.bytes.size,
		)
		assertEquals(samples.size, watched)
	}

	@Test
	fun theSpectrumKeepsMovingOnThe24BitWay() {
		val drawn = CountDownLatch(1)
		equalizer.graph().installFrameTap { drawn.countDown() }
		open(fileBitDepth = 24)
		play(studioSamples(FRAMES))

		assertTrue(drawn.await(10, TimeUnit.SECONDS), "the spectrum got nothing")
	}

	@Test
	fun theEqualizerWorksFromTheMiddleOfASongAndGivesThe24BitsBackWhenItIsFlat() {
		val samples: IntArray = studioSamples(FRAMES)
		open(fileBitDepth = 24)
		play(samples)
		equalizer.graph().preGain(0.5)
		play(samples)
		equalizer.graph().preGain(1.0)
		play(samples)

		assertEquals(listOf<PcmFormat?>(STUDIO, SHORTENED, STUDIO), written.tracks.map { it.format })
		assertEquals(3L * FRAMES, offeredFrames)
		assertEquals(FRAMES * 2 * Short.SIZE_BYTES, written.tracks[1].bytes.size)
		assertStudioSamples(samples, written.tracks.last())
	}

	@Test
	fun anotherSpeedGoesOutIn16Bits() {
		open(fileBitDepth = 24)
		sink.playbackParameters = PlaybackParameters(1.5f)
		play(studioSamples(FRAMES))

		assertEquals(SHORTENED, written.tracks.single().format)
		assertEquals(false, session.state.value.isActive)
	}

	@Test
	fun soundWithoutADepthOfItsOwnAndSoundThatMayNotStayWholeGoOutIn16Bits() {
		open(fileBitDepth = null)
		play(studioSamples(FRAMES))
		assertEquals(SHORTENED, written.tracks.single().format)

		sink.flush()
		session.wish(false)
		open(fileBitDepth = 24)
		play(studioSamples(FRAMES))
		assertEquals(listOf<PcmFormat?>(SHORTENED, SHORTENED), written.tracks.map { it.format })
	}

	@Test
	fun aValueThatNo24BitFileHoldsEndsTheClaim() {
		open(fileBitDepth = 24)
		play(studioSamples(FRAMES))
		val between: ByteBuffer = floats(studioSamples(FRAMES))
		between.putFloat(0, 1f / 3)
		play(between)

		assertEquals(listOf<PcmFormat?>(STUDIO, SHORTENED), written.tracks.map { it.format })
		assertEquals(false, session.state.value.isActive)
	}
}
