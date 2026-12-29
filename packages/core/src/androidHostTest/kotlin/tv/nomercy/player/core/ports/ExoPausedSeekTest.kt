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
import kotlin.test.assertTrue

private const val SEEK_TARGET = 4.0
private const val ROUNDS = 400
private const val STEP_MILLIS = 100L
private const val PAUSE_MILLIS = 10L

private val FILM: String =
	"#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n#EXT-X-PLAYLIST-TYPE:VOD\n" +
		(0..2).joinToString("") { index -> "#EXTINF:2.0,\nseg$index.ts\n" } +
		"#EXT-X-ENDLIST\n"

/** A seek on a paused film says where it landed; no ticker runs to say it later. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExoPausedSeekTest {
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val server = MockWebServer()
	private val video = ExoPlayerVideoBackend(context)

	@AfterTest
	fun close() {
		video.release()
		server.shutdown()
	}

	@Test
	fun aSeekWhilePausedReportsTheNewPosition() {
		server.dispatcher =
			object : Dispatcher() {
				override fun dispatch(request: RecordedRequest): MockResponse =
					if (request.path.orEmpty().endsWith(".m3u8")) {
						MockResponse().setBody(FILM)
					} else {
						MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)
					}
			}
		val times: MutableList<Any?> = mutableListOf()
		video.on(CanonicalBackendEvent.TIME_UPDATE) { time -> times += time }
		CoroutineScope(Dispatchers.Unconfined).launch {
			video.load(server.url("/film.m3u8").toString(), LoadOptions())
		}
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
