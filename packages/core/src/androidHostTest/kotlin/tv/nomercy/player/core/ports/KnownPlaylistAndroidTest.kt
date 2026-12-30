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
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.BufferState
import tv.nomercy.player.testing.TestItem
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal const val INDEX = "/film.m3u8"
private const val OTHER = "/other.m3u8"
private const val TOKEN = "Bearer sample"

@OptIn(UnstableApi::class)
abstract class PlaylistRig {
	protected val server = MockWebServer()
	private val context: Context = ApplicationProvider.getApplicationContext()
	private val database = StandaloneDatabaseProvider(context)
	protected val disk = SimpleCache(context.cacheDir.resolve("playlist"), NoOpCacheEvictor(), database)
	private val holder = Class.forName("tv.nomercy.player.core.ports.SeekCache")
	private val previous = ReflectionHelpers.getStaticField<SimpleCache?>(holder, "instance")

	// Robolectric replaces the SQLite connections between tests. A cache from the old application cannot use them.
	init {
		ReflectionHelpers.setStaticField(holder, "instance", disk)
	}

	protected val video = ExoPlayerVideoBackend(context)
	protected val failures = mutableListOf<EngineFailure>()
	protected val requests = CopyOnWriteArrayList<RecordedRequest>()

	init {
		video.on(CanonicalBackendEvent.ERROR) { if (it is EngineFailure) failures += it }
	}

	@AfterTest
	fun close() {
		try {
			video.release()
			shadowOf(Looper.getMainLooper()).idle()
			server.shutdown()
		} finally {
			// The disk stays open: a canceled download may still write its last bytes, as in the app.
			ReflectionHelpers.setStaticField(holder, "instance", previous)
		}
	}

	protected fun serve(answer: (String) -> MockResponse) {
		server.dispatcher =
			object : Dispatcher() {
				override fun dispatch(request: RecordedRequest): MockResponse {
					requests += request
					return answer(request.path.orEmpty())
				}
			}
		server.start()
	}

	protected suspend fun until(done: () -> Boolean) {
		val finished =
			withTimeoutOrNull(12_000) {
				while (!done()) {
					shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
					delay(10)
				}
				true
			}
		assertTrue(finished == true, "Timed out: $requests, failures=$failures, buffered=${video.buffered()}")
	}

	protected fun CoroutineScope.open(
		path: String = INDEX,
		options: LoadOptions = LoadOptions(),
	) {
		launch { video.load(server.url(path).toString(), options) }
	}
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownPlaylistAndroidTest : PlaylistRig() {
	// line/credentials
	@Test
	fun changingFilmsKeepsTheConfiguredAuthorizationOnBothRequests() =
		runBlocking {
			serve { MockResponse().setResponseCode(403) }
			video.authHeaders.provider = { mapOf("Authorization" to TOKEN) }
			open()
			until { failures.isNotEmpty() }
			open(OTHER)
			until { failures.size == 2 }
			assertEquals(listOf(INDEX, OTHER), requests.map { it.path })
			assertEquals(listOf(TOKEN, TOKEN), requests.map { it.getHeader("Authorization") })
		}

	private suspend fun CoroutineScope.expectFailedItem(content: String) {
		serve { if (it == INDEX) MockResponse().setBody(content) else MockResponse().setResponseCode(404) }
		val player = ComposedPlayer(video, storage = InMemoryStorage())
		val failed = mutableListOf<String>()
		player.on(CoreEvents.ItemFailed) { failed += it.item.id }
		try {
			launch {
				player.setup()
				player.load(TestItem("film", server.url(INDEX).toString()))
			}
			until { failed.isNotEmpty() }
			assertEquals(listOf("film"), failed)
			assertEquals(BufferState.IDLE, player.bufferState())
		} finally {
			player.dispose()
		}
	}

	// errors/broken-playlist
	@Test
	fun anUnreadablePlaylistFailsAfterOneDownload() =
		runBlocking {
			expectFailedItem("<html>Unavailable</html>")
			assertEquals(listOf(INDEX), requests.map { it.path })
		}

	// errors/no-variants
	@Test
	fun aMasterWithOnlyAnUnplayablePictureTrackFails() =
		runBlocking {
			val master = "#EXTM3U\n#EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=40000,URI=\"preview.m3u8\"\n"
			expectFailedItem(master)
			assertEquals(listOf(INDEX), requests.map { it.path }.distinct())
		}

	// errors/missing-manifest
	@Test
	fun aMissingPlaylistNamesTheFilmThatWasOpening() =
		runBlocking {
			serve { MockResponse().setResponseCode(404) }
			val first = TestItem("first", server.url(INDEX).toString())
			val second = TestItem("second", server.url(OTHER).toString())
			val player = ComposedPlayer(video, storage = InMemoryStorage())
			val failed = mutableListOf<Pair<String, Any?>>()
			player.on(CoreEvents.ItemFailed) { failed += it.item.id to it.error.context["httpStatus"] }
			try {
				launch {
					player.setup()
					player.queue(listOf(first, second))
					player.next()
				}
				until { failed.isNotEmpty() }
				assertEquals(listOf(OTHER), requests.map { it.path })
				assertEquals(listOf(second.id to 404), failed.toList())
			} finally {
				player.dispose()
			}
		}
}
