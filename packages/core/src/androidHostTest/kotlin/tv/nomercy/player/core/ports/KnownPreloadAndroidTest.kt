// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.os.Looper
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownPreloadAndroidTest {
	private val video = ExoPlayerVideoBackend(ApplicationProvider.getApplicationContext())
	private val scope = CoroutineScope(Dispatchers.Unconfined)
	private val server = MockWebServer()
	private val requested = CountDownLatch(1)
	private val release = CountDownLatch(1)
	private val next = "/next.wav"

	@AfterTest
	fun close() {
		release.countDown()
		scope.cancel()
		video.release()
		shadowOf(Looper.getMainLooper()).idle()
		server.shutdown()
	}

	private fun silence(): ByteArray {
		val frames = 48_000
		val format = AudioFormat(frames.toFloat(), 16, 2, true, false)
		val input = ByteArray(frames * format.frameSize).inputStream()
		val output = ByteArrayOutputStream()
		AudioInputStream(input, format, frames.toLong()).use {
			AudioSystem.write(it, AudioFileFormat.Type.WAVE, output)
		}
		return output.toByteArray()
	}

	private fun serve() {
		val sound = silence()
		server.dispatcher =
			object : Dispatcher() {
				override fun dispatch(request: RecordedRequest): MockResponse {
					if (request.path == next) {
						requested.countDown()
						check(release.await(40, TimeUnit.SECONDS))
					}
					return MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(sound))
				}
			}
	}

	private fun waitFor(condition: () -> Boolean) {
		val reached = inRealTime(shadowOf(Looper.getMainLooper())::idleFor, condition)
		assertTrue(reached, "State ${video.state()}, requests ${server.requestCount}")
	}

	// queue/preload-reuse queue/partial-preload
	@Test
	fun selectingThePreloadingTitleContinuesItsFirstRequestWithoutPreparingAgain() {
		serve()
		val first = server.url("/first.wav").toString()
		val second = server.url(next).toString()
		scope.launch { video.load(first, LoadOptions()) }
		waitFor { video.exoPlayer.playbackState == Player.STATE_READY && !video.exoPlayer.isLoading }
		val before = server.requestCount
		video.prerollSource(second, LoadOptions())
		waitFor { requested.count == 0L }
		assertFalse(video.isSourcePrerolled(second, LoadOptions()))

		scope.launch {
			video.load(second, LoadOptions())
			video.play()
		}
		waitFor { selected() == second && video.exoPlayer.playWhenReady }
		release.countDown()
		waitFor { video.exoPlayer.isPlaying }
		assertEquals(before + 1, server.requestCount)
		assertEquals(second, selected())
	}

	private fun selected(): String {
		val item = video.exoPlayer.currentMediaItem
		return item?.localConfiguration?.uri.toString()
	}

	// start/type-fallback
	@Test
	fun anExtensionlessSegmentTooShortToSniffUsesItsHttpAudioType() {
		// Two silent ADTS frames are too short for the four-frame probe.
		val sound = Base64.getDecoder().decode("//FMgAG//CEQBGCMHP/xTIABv/whEARgjBw=")
		val list = "#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:0.043,\npart\n#EXT-X-ENDLIST\n"
		server.enqueue(MockResponse().setBody(list))
		server.enqueue(MockResponse().setHeader("Content-Type", "audio/aac").setBody(Buffer().write(sound)))
		scope.launch { video.load(server.url("/sound.m3u8").toString(), LoadOptions()) }
		val output = video.exoPlayer
		waitFor { output.currentTracks.groups.isNotEmpty() }
		val formats = output.currentTracks.groups.map { it.getTrackFormat(0).sampleMimeType }
		assertTrue(MimeTypes.AUDIO_AAC in formats, formats.toString())
	}
}
