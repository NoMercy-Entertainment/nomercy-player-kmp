// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import tv.nomercy.player.core.device.BitPerfectReason
import tv.nomercy.player.core.device.StereoOutput
import tv.nomercy.player.core.device.UsbConverterAudioManager
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val FADE_MS = 200L
private const val WAV_HEADER_BYTES = 44
private const val FRAME_BYTES = 2 * PCM_24_BYTES

/** A real ExoPlayer plays real files to a converter that takes 24 bits at 96 kHz. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [UsbConverterAudioManager::class, StereoOutput::class, PacedAudioTrack::class])
class BitPerfectPlaybackTest {
	@get:Rule
	val folder = TemporaryFolder()

	private val written = WrittenSound()
	private val scope = CoroutineScope(Dispatchers.Main)
	private val backend = ExoPlayerAudioBackend(ApplicationProvider.getApplicationContext(), scope)

	private val failures: MutableList<Any?> = mutableListOf()

	@BeforeTest
	fun listen() {
		ShadowAudioTrack.addAudioDataListener(written)
		backend.on(BackendEvents.STREAM_ERROR) { failures += it }
	}

	@AfterTest
	fun release() {
		scope.cancel()
		backend.release()
		shadowOf(Looper.getMainLooper()).idle()
		ShadowAudioTrack.resetTest()
	}

	private fun wav(
		name: String,
		samples: IntArray,
	): String {
		val data: ByteArray = samples.toPcm24()
		val file: ByteBuffer = ByteBuffer.allocate(WAV_HEADER_BYTES + data.size).order(ByteOrder.LITTLE_ENDIAN)
		file.put("RIFF".toByteArray()).putInt(WAV_HEADER_BYTES - 8 + data.size).put("WAVEfmt ".toByteArray())
		file.putInt(16).putShort(1).putShort(2)
		file.putInt(STUDIO_RATE).putInt(STUDIO_RATE * FRAME_BYTES).putShort(FRAME_BYTES.toShort()).putShort(24)
		file.put("data".toByteArray()).putInt(data.size).put(data)
		val target: File = folder.newFile(name)
		target.writeBytes(file.array())
		return target.toURI().toString()
	}

	/** The clock of the player runs as fast as the real one: its own threads need that time to load and decode. */
	private fun waitFor(
		what: String,
		isReached: () -> Boolean,
	) {
		val started = TimeSource.Monotonic.markNow()
		var shownMs = 0L
		while (!isReached() && started.elapsedNow() < 30.seconds) {
			val passedMs: Long = started.elapsedNow().inWholeMilliseconds
			shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(passedMs - shownMs))
			shownMs = passedMs
		}
		val now = listOf(backend.bitPerfectState.value, backend.state(), backend.buffered(), failures, written.tracks.size)
		assertTrue(isReached(), "$what never came: $now")
	}

	private fun waitForReason(reason: BitPerfectReason): Unit =
		waitFor("$reason") { backend.bitPerfectState.value.reason == reason }

	@Test
	fun aStudioFileReachesTheOutputAsItIsInTheFile() {
		val samples: IntArray = studioSamples(frames = STUDIO_RATE)
		val song: String = wav("song.wav", samples)
		scope.launch {
			backend.load(song, LoadOptions())
			backend.play()
		}

		waitForReason(BitPerfectReason.ACTIVE)
		waitFor("the whole song") {
			written.tracks
				.sumOf { it.bytes.size } >= samples.size * PCM_24_BYTES
		}
		assertContentEquals(
			samples.toPcm24().drop(FADED_FRAMES * FRAME_BYTES),
			written.tracks
				.single()
				.bytes
				.drop(FADED_FRAMES * FRAME_BYTES),
		)
	}

	@Test
	fun afterACrossfadeTheNextSongIsActiveOnTheOtherEngine() {
		val first: String = wav("first.wav", studioSamples(frames = 10 * STUDIO_RATE))
		val second: String = wav("second.wav", studioSamples(frames = 10 * STUDIO_RATE, seed = 2))
		scope.launch {
			backend.load(first, LoadOptions())
			backend.play()
		}
		waitForReason(BitPerfectReason.ACTIVE)

		scope.launch { backend.loadSecondary(second) }
		waitFor("the second song") { backend.secondaryReady() }
		scope.launch { backend.crossfade(FADE_MS, CrossfadeCurve.EQUAL_POWER) }
		waitForReason(BitPerfectReason.CROSSFADE)
		waitForReason(BitPerfectReason.ACTIVE)

		backend.disposeSecondary()
		assertEquals(BitPerfectReason.ACTIVE, backend.bitPerfectState.value.reason)
		backend.volume(0.5f)
		waitForReason(BitPerfectReason.SOFTWARE_GAIN)
	}
}
