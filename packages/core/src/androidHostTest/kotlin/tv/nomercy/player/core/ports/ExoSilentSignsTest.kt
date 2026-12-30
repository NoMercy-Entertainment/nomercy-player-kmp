// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.os.Looper
import androidx.media3.decoder.DecoderInputBuffer.InsufficientCapacityException
import androidx.media3.exoplayer.audio.AudioSink
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import tv.nomercy.player.core.device.Part
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val EMPTY_PLAYLIST: String = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n#EXT-X-ENDLIST\n"
private const val ROUNDS = 1_000
private const val STEP_MILLIS = 250L
private const val PAUSE_MILLIS = 10L
private const val ANSWER_MILLIS = 100L

private fun box(
	type: String,
	body: String,
): ByteArray {
	val size: Int = 8 + body.length
	val number = ByteArray(4) { (size ushr (8 * (3 - it))).toByte() }
	return number + type.encodeToByteArray() + body.encodeToByteArray()
}

/** What the Android engine says where ExoPlayer itself stays silent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoSilentSignsTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val server = MockWebServer()
	private val video = ExoPlayerVideoBackend(context)
	private val failures: MutableList<String> = mutableListOf()

	@Test
	fun aSkippedSoundSampleIdentifiesTheSoundDecoder() {
		val damage = reportedDamage()
		video.exoPlayer.analyticsCollector.onAudioCodecError(InsufficientCapacityException(1024, 2048))
		assertEquals(listOf(Damage(0.0, Part.SOUND_DECODER)), damage)
		assertTrue(failures.isEmpty())
	}

	@Test
	fun aSkippedPictureSampleIdentifiesTheVideoDecoder() {
		val damage = reportedDamage()
		video.exoPlayer.analyticsCollector.onVideoCodecError(InsufficientCapacityException(4096, 8192))
		assertEquals(listOf(Damage(0.0, Part.VIDEO_DECODER)), damage)
		assertTrue(failures.isEmpty())
	}

	@Test
	fun aSinkDiscontinuityAndCodecSetupErrorsDoNotMeanLostSamples() {
		val damage = reportedDamage()
		val collector = video.exoPlayer.analyticsCollector
		collector.onAudioSinkError(AudioSink.UnexpectedDiscontinuityException(500_000, 0))
		collector.onAudioCodecError(IllegalStateException("audio setup"))
		collector.onVideoCodecError(IllegalStateException("video setup"))
		assertTrue(damage.isEmpty())
		assertTrue(failures.isEmpty())
	}

	private fun reportedDamage(): List<Damage> {
		val damage = mutableListOf<Damage>()
		video.on(CanonicalBackendEvent.SOURCE_DAMAGED) { damage += assertIs<Damage>(it) }
		serve { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }
		load(server.url("/film.mp4").toString())
		return damage
	}

	@AfterTest
	fun close() {
		video.release()
		runCatching { server.shutdown() }
	}

	private fun serve(answer: (String) -> MockResponse) {
		server.dispatcher =
			object : Dispatcher() {
				override fun dispatch(request: RecordedRequest): MockResponse = answer(request.path.orEmpty())
			}
		server.start()
	}

	private fun load(url: String) {
		video.on(CanonicalBackendEvent.ERROR) { failures += (it as EngineFailure).code }
		CoroutineScope(Dispatchers.Unconfined).launch { video.load(url, LoadOptions()) }
		// The load is posted to the main thread.
		shadowOf(Looper.getMainLooper()).idle()
	}

	private fun idleUntil(done: () -> Boolean): Boolean {
		repeat(ROUNDS) {
			shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(STEP_MILLIS))
			if (done()) return true
			Thread.sleep(PAUSE_MILLIS)
		}

		return false
	}

	@Test
	fun aFinishedPlaylistWithoutAPieceIsAnError() {
		serve { MockResponse().setBody(EMPTY_PLAYLIST) }

		load(server.url("/stream.m3u8").toString())

		assertTrue(idleUntil { "core:media/empty-playlist" in failures }, "$failures")
		assertEquals(listOf("core:media/empty-playlist"), failures)
	}

	@Test
	fun aMissingPlainFileIsAskedForOnlyOnce() {
		// Late enough for the engine to stand in its own timeline first, as on a real line.
		serve { MockResponse().setResponseCode(404).setHeadersDelay(ANSWER_MILLIS, TimeUnit.MILLISECONDS) }
		load(server.url("/clip.mp4").toString())
		assertTrue(idleUntil { failures.isNotEmpty() })
		assertEquals(1, server.requestCount)
		assertEquals(listOf("core:stream/media-absent"), failures)
	}

	@Test
	fun aRefusedRequestSaysThatTheLineIsAway() {
		server.start()
		val url: String = server.url("/film.mp4").toString()
		server.shutdown()
		assertFalse(video.isLineAway)

		load(url)

		assertTrue(idleUntil { video.isLineAway })
	}

	@Test
	fun aProtectedFileThatShowsNothingEndsAsProtected() {
		val file: ByteArray = box("ftyp", "isom0000") + box("moov", "....stsd....encv....")
		// A new buffer for each request; a served one is empty afterwards.
		serve { MockResponse().setBody(Buffer().write(file)) }

		load(server.url("/film.mp4").toString())

		video.lookForProtection()

		assertTrue(idleUntil { "core:media/no-key" in failures }, "$failures")
	}

	@Test
	fun anIndexThatCannotBeReadIsLoggedAndEndsNothing() {
		serve { MockResponse().setResponseCode(404) }
		load(server.url("/film.mp4").toString())

		video.lookForProtection()

		val logged = { ShadowLog.getLogs().any { it.msg.startsWith("the index of a file") } }
		assertTrue(idleUntil(logged))
		assertFalse("core:media/no-key" in failures)
	}
}
