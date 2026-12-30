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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun playlist(
	type: String,
	ended: Boolean,
	segments: Int,
	sequence: Int,
): String =
	listOfNotNull(
		"#EXTM3U",
		"#EXT-X-VERSION:3",
		"#EXT-X-TARGETDURATION:2",
		"#EXT-X-MEDIA-SEQUENCE:$sequence",
		type.takeIf { it.isNotEmpty() }?.let { "#EXT-X-PLAYLIST-TYPE:$it" },
		(0 until segments).joinToString("\n") { index -> "#EXTINF:2.0,\nseg$index.ts" },
		"#EXT-X-ENDLIST".takeIf { ended },
	).joinToString("\n", postfix = "\n")

/** ExoPlayer against a playlist served here: open is live, ended is not. Segments never answer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoLiveStreamTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val server = MockWebServer()
	private val video = ExoPlayerVideoBackend(context)

	@Volatile private var type: String = ""

	@Volatile private var ended: Boolean = false

	@Volatile private var segments: Int = 3

	private val said: MutableList<Boolean> = mutableListOf()

	@AfterTest
	fun close() {
		video.release()
		server.shutdown()
	}

	@Test
	fun anOpenPlaylistIsLiveUntilItEnds() {
		load()
		assertTrue(idleUntil { video.isLive() }, "an open playlist is live")

		ended = true

		assertTrue(idleUntil { !video.isLive() }, "an ended playlist is not live")
		assertEquals(listOf(true, false), said)
	}

	// line/playlist-duration
	@Test
	fun aRecordingCountsOnlyItsOwnSegmentsAsItGrowsFromALateSequence() {
		type = "EVENT"
		val lengths: MutableList<Double> = mutableListOf()
		video.on(CanonicalBackendEvent.DURATION_CHANGE) { lengths += video.duration() }
		load(sequence = 528)
		assertTrue(idleUntil { video.duration() > 0.0 })
		assertEquals(6.0, video.duration())

		segments = 6

		assertTrue(idleUntil { lengths.isNotEmpty() }, "a longer playlist is said")
		assertEquals(12.0, lengths.last())
	}

	@Test
	fun aGrowingPlaylistIsOpen() {
		type = "EVENT"

		load()

		assertTrue(idleUntil { video.isLive() })
	}

	@Test
	fun theItemCarriesWhereToStayOnALiveStream() {
		load()

		assertTrue(idleUntil { video.isLive() })
		val follow = checkNotNull(video.exoPlayer.currentMediaItem).liveConfiguration
		assertEquals(6_000L, follow.targetOffsetMs)
		assertEquals(1.05f, follow.maxPlaybackSpeed)
		assertEquals(1.0f, follow.minPlaybackSpeed)
	}

	@Test
	fun theAppsOwnLiveSettingsAreOnTheItem() {
		video.setLiveSync(LiveSyncOptions(targetLatency = 3.0, maxCatchUpRate = 1.0))

		load()

		assertTrue(idleUntil { video.isLive() })
		val follow = checkNotNull(video.exoPlayer.currentMediaItem).liveConfiguration
		assertEquals(3_000L, follow.targetOffsetMs)
		assertEquals(1.0f, follow.maxPlaybackSpeed)
	}

	@Test
	fun aFilmIsNeverLive() {
		type = "VOD"
		ended = true

		load()
		idleUntil { video.duration() > 0.0 }

		assertEquals(6.0, video.duration())
		assertEquals(emptyList(), said)
	}

	@Test
	fun aDecoderErrorDoesNotReplaceTheConnectionBeingRetried() {
		val connection = failure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
		val decode = failure(PlaybackException.ERROR_CODE_DECODING_FAILED)
		assertEquals(connection, outageCause(connection, decode))
		assertEquals(decode, outageCause(null, decode))
	}

	@Test
	fun aDecodeErrorOnALiveStreamPlaysOn() {
		val played: MutableList<String> = mutableListOf()
		load()
		assertTrue(idleUntil { video.isLive() })
		video.on(CanonicalBackendEvent.PLAY) { played += "play" }
		video.exoPlayer.playWhenReady = true
		video.exoPlayer.stop()

		assertTrue(video.restartAfterDecodeError(failure(PlaybackException.ERROR_CODE_DECODING_FAILED)))

		assertTrue(idleUntil { played.isNotEmpty() && video.exoPlayer.playbackState != Player.STATE_IDLE })
	}

	@Test
	fun anotherErrorOnALiveStreamStands() {
		load()
		assertTrue(idleUntil { video.isLive() })

		assertFalse(video.restartAfterDecodeError(failure(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)))
	}

	@Test
	fun aDecodeErrorOnAFilmStands() {
		type = "VOD"
		ended = true
		load()
		idleUntil { video.duration() > 0.0 }

		assertFalse(video.restartAfterDecodeError(failure(PlaybackException.ERROR_CODE_DECODING_FAILED)))
	}

	private fun failure(code: Int): PlaybackException = PlaybackException(null, null, code)

	private fun load(sequence: Int = 0) {
		server.dispatcher =
			object : Dispatcher() {
				override fun dispatch(request: RecordedRequest): MockResponse =
					if (request.path.orEmpty().endsWith(".m3u8")) {
						MockResponse().setBody(playlist(type, ended, segments, sequence))
					} else {
						MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
					}
			}
		video.on(CanonicalBackendEvent.LIVE) { said += video.isLive() }
		CoroutineScope(Dispatchers.Unconfined).launch {
			video.load(server.url("/stream.m3u8").toString(), LoadOptions())
		}
	}

	// The loader threads are real and the loopers are Robolectric's, so both get time.
	private fun idleUntil(done: () -> Boolean): Boolean {
		repeat(ROUNDS) {
			shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(STEP_MILLIS))
			if (done()) return true
			Thread.sleep(PAUSE_MILLIS)
		}

		return false
	}

	private companion object {
		private const val ROUNDS = 1_000
		private const val STEP_MILLIS = 250L
		private const val PAUSE_MILLIS = 10L
	}
}
