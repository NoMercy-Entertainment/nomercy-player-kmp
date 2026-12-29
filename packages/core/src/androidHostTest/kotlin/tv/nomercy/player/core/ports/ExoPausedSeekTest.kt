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
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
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
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SEEK_TARGET = 4.0
private const val ROUNDS = 400
private const val STEP_MILLIS = 100L
private const val PAUSE_MILLIS = 10L
private const val PLAYLIST = "/film.m3u8"
private const val MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nmedia.m3u8\n"

private val FILM: String =
	"#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n#EXT-X-PLAYLIST-TYPE:VOD\n" +
		(0..2).joinToString("") { index -> "#EXTINF:2.0,\nseg$index.ts\n" } +
		"#EXT-X-ENDLIST\n"

/** Real HLS requests with the player paused before the first frame. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoPausedSeekTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val server = MockWebServer()
	private val video = ExoPlayerVideoBackend(context)

	private fun openFilm(positionMs: Long = 0L) {
		CoroutineScope(Dispatchers.Unconfined).launch {
			video.load(server.url(PLAYLIST).toString(), LoadOptions(startPositionMs = positionMs))
		}
	}

	private fun refused(status: Int) {
		server.dispatcher =
			object : Dispatcher() {
				override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(status)
			}
		val failures = mutableListOf<EngineFailure>()
		video.on(CanonicalBackendEvent.ERROR) { failure -> if (failure is EngineFailure) failures += failure }
		openFilm()
		assertTrue(idleUntil { failures.isNotEmpty() })
		assertEquals(status, failures.single().httpStatus)
		assertEquals(1, server.requestCount)
	}

	@Test
	fun aForbiddenPlaylistIsAskedForOnlyOnce() = refused(403)

	@Test
	fun aServerErrorOpensThePlaylistOnlyOnce() = refused(500)

	@Test
	fun aMissingPlaylistIsAskedForOnlyOnce() = refused(404)

	@Test
	fun anExpiredTokenReturnsToThePlayerWithoutRepeatingIt() = refused(401)

	@Test
	fun skippingMissingPiecesDoesNotOpenTheMasterAgain() {
		server.dispatcher =
			object : Dispatcher() {
				override fun dispatch(request: RecordedRequest): MockResponse =
					when (request.path) {
						PLAYLIST -> MockResponse().setBody(MASTER)
						"/media.m3u8" -> MockResponse().setBody(FILM)
						else -> MockResponse().setResponseCode(404)
					}
			}
		val missing = mutableListOf<LostPiece>()
		video.on(CanonicalBackendEvent.ERROR) { failure ->
			(failure as? EngineFailure)?.lostPiece?.let(missing::add)
		}
		repeat(3) { index ->
			openFilm(index * 2_000L)
			assertTrue(idleUntil { missing.size > index })
			assertEquals(index * 2.0, missing[index].startSeconds)
		}
		assertEquals(1, server.playlistRequests())
	}

	@Test
	fun theBusyPlaylistOpensTwiceWithoutReportingFailure() {
		server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "3"))
		server.enqueue(MockResponse().setBody(FILM))
		server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
		val failures = mutableListOf<Any?>()
		video.on(CanonicalBackendEvent.ERROR) { failure -> failures += failure }
		openFilm()
		assertTrue(idleUntil { video.duration() > 0.0 })
		assertEquals(2, server.playlistRequests())
		assertTrue(failures.isEmpty())
	}

	@OptIn(UnstableApi::class)
	@Test
	fun aServerFaultGoesStraightToThePlayerOnlyWhileOpening() {
		val pieces = PieceState()
		val policy = PendingSegmentRetryPolicy(pieces = pieces)
		val spec = DataSpec(android.net.Uri.parse("https://example.com/film.m3u8"))

		fun delayFor(
			status: Int,
			type: Int = C.DATA_TYPE_MANIFEST,
		): Long {
			val error = InvalidResponseCodeException(status, null, null, emptyMap(), spec, byteArrayOf())
			val info = LoadErrorInfo(LoadEventInfo(1L, spec, 0L), MediaLoadData(type), error, 1)
			return policy.getRetryDelayMsFor(info)
		}

		for (status in listOf(401, 403, 404, 410, 500, 501, 505)) {
			assertEquals(C.TIME_UNSET, delayFor(status), "HTTP $status")
		}
		for (status in listOf(429, 502, 503, 504, 522)) {
			assertTrue(delayFor(status) >= 0L, "HTTP $status")
		}
		pieces.canPlay = true
		assertTrue(delayFor(500, C.DATA_TYPE_MEDIA) >= 0L)
		assertTrue(delayFor(404, C.DATA_TYPE_MEDIA) > 0L)
		assertTrue(delayFor(410, C.DATA_TYPE_MEDIA) > 0L)
		assertEquals(C.TIME_UNSET, delayFor(403, C.DATA_TYPE_MEDIA))
		pieces.newSource(SourceNow())
		assertEquals(C.TIME_UNSET, delayFor(500))
	}

	@OptIn(UnstableApi::class)
	@Test
	fun theBusyPlaylistWaitsForTheSecondsTheServerAskedFor() {
		val spec = DataSpec(android.net.Uri.parse("https://example.com/film.m3u8"))
		val headers = mapOf("retry-after" to listOf("3"))
		val error = InvalidResponseCodeException(503, null, null, headers, spec, byteArrayOf())
		val info = LoadErrorInfo(LoadEventInfo(1L, spec, 0L), MediaLoadData(C.DATA_TYPE_MANIFEST), error, 1)
		assertEquals(3_000L, PendingSegmentRetryPolicy().getRetryDelayMsFor(info))
	}

	@AfterTest
	fun close() {
		video.release()
		server.shutdown()
	}

	private fun serveFilm() {
		server.dispatcher =
			object : Dispatcher() {
				override fun dispatch(request: RecordedRequest): MockResponse =
					if (request.path.orEmpty().endsWith(".m3u8")) {
						MockResponse().setBody(FILM)
					} else {
						MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
					}
			}
	}

	@OptIn(UnstableApi::class)
	@Test
	fun restartingTheCurrentPieceKeepsTheResumeAndChoicesWithoutAnnouncingAnotherLoad() {
		serveFilm()
		openFilm(2_500L)
		assertTrue(idleUntil { video.duration() > 0.0 })
		val player = video.exoPlayer
		val selector = player.trackSelector
		require(selector is LineTrackSelector)
		val choices =
			player.trackSelectionParameters
				.buildUpon()
				.setPreferredAudioLanguage("ja")
				.setPreferredTextLanguage("en")
				.build()
		player.trackSelectionParameters = choices
		player.setPlaybackSpeed(1.25f)
		player.volume = 0.4f
		val events = mutableListOf<String>()
		val states = mutableListOf<Int>()
		player.addListener(
			object : Player.Listener {
				override fun onPlaybackStateChanged(playbackState: Int) {
					states += playbackState
				}
			},
		)
		watchRestartEvents(events)
		selector.factory.start.cancel(0L, 2_390_000, neededNow = true)
		shadowOf(Looper.getMainLooper()).idle()
		assertEquals(listOf(Player.STATE_IDLE, Player.STATE_BUFFERING), states)
		assertEquals(emptyList(), events)
		assertEquals(2_500L, player.currentPosition)
		assertEquals(choices, player.trackSelectionParameters)
		assertEquals(1.25f, player.playbackParameters.speed)
		assertEquals(0.4f, player.volume)
	}

	private fun watchRestartEvents(events: MutableList<String>) {
		val watched =
			listOf(
				CanonicalBackendEvent.LOAD_START,
				CanonicalBackendEvent.CAN_PLAY,
				CanonicalBackendEvent.LOADED_METADATA,
				CanonicalBackendEvent.PLAYING,
				CanonicalBackendEvent.WAITING,
				CanonicalBackendEvent.ENDED,
				CanonicalBackendEvent.ERROR,
			)
		watched.forEach { event -> video.on(event) { events += event } }
	}

	@Test
	fun aSeekWhilePausedReportsTheNewPosition() {
		serveFilm()
		val times: MutableList<Any?> = mutableListOf()
		video.on(CanonicalBackendEvent.TIME_UPDATE) { time -> times += time }
		openFilm()
		assertTrue(idleUntil { video.duration() > 0.0 }, "the film never loaded")
		times.clear()

		video.currentTime(SEEK_TARGET)
		idleUntil { times.isNotEmpty() }

		assertEquals(SEEK_TARGET, times.lastOrNull())
	}

	private fun idleUntil(condition: () -> Boolean): Boolean {
		repeat(ROUNDS) {
			if (condition()) return true
			shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(STEP_MILLIS))
			Thread.sleep(PAUSE_MILLIS)
		}
		return condition()
	}
}

private fun MockWebServer.playlistRequests(): Int =
	List(requestCount) { requireNotNull(takeRequest(1, TimeUnit.SECONDS)).path }.count { it == PLAYLIST }
