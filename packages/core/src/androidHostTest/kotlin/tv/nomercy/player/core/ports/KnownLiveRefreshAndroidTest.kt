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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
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
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KnownLiveRefreshAndroidTest {
	private val feed = LiveFeed()

	@AfterTest
	fun close() = feed.close()

	// live/blocking-fallback
	@Test
	fun aRejectedBlockingRefreshIsRetriedWithoutTheBlockingParameters() {
		feed.open { _, number ->
			when (number) {
				1 -> MockResponse().setBody(lowLatency())
				2 -> MockResponse().setResponseCode(BAD_REQUEST)
				else -> MockResponse().setBody(window())
			}
		}

		feed.await { updates().size >= THREE_REQUESTS }
		assertEquals("44", updates()[1].queryParameter(SEQUENCE))
		assertEquals(updates().first(), updates()[2])
	}

	// live/delta-recovery
	@Test
	fun anUpdateThatSkipsUnknownSegmentsTriggersAFullRefresh() {
		feed.open { _, number ->
			val text =
				when (number) {
					1 -> lowLatency()
					2 -> window(first = 50, tags = "#EXT-X-SKIP:SKIPPED-SEGMENTS=2", count = 0) + "#EXTINF:4.0,\n52.ts\n"
					else -> window(first = 50)
				}
			MockResponse().setBody(text)
		}

		feed.await { updates().size >= THREE_REQUESTS }
		assertEquals("YES", updates()[1].queryParameter("_HLS_skip"))
		assertEquals(updates().first(), updates()[2])
	}

	// live/refresh-parts
	@Test
	fun theRefreshAsksForTheHintedPartUntilItIsActuallyPublished() {
		feed.open { _, _ -> MockResponse().setBody(lowLatency()) }
		feed.await { updates().size >= 2 }
		val request = updates()[1]
		assertEquals("44", request.queryParameter(SEQUENCE))
		assertEquals("1", request.queryParameter("_HLS_part"))
	}

	// live/preserve-query
	@Test
	fun refreshParametersPreserveTheSignedQueryIncludingEscapesAndRepeatedKeys() {
		val query = "sig=a%2Bb%2Fc%3D&track=one&track=two"
		feed.open("$CHANNEL?$query") { _, _ -> MockResponse().setBody(lowLatency()) }
		feed.await { updates().size >= 2 }
		val refresh = updates()[1]
		assertEquals("44", refresh.queryParameter(SEQUENCE))
		assertTrue(refresh.encodedQuery.orEmpty().startsWith("$query&"), refresh.toString())
	}

	// live/parts-only
	@Test
	fun anIndependentPartCanStartTheStreamBeforeAnyCompleteSegment() {
		val parts =
			window(count = 0, tags = "#EXT-X-PART-INF:PART-TARGET=4.0") +
				"#EXT-X-PART:DURATION=4.0,URI=\"0.ts\",INDEPENDENT=YES\n"
		feed.open(segment = feed::sample) { _, _ -> MockResponse().setBody(parts) }
		feed.await { feed.video.isLive() && feed.video.exoPlayer.bufferedPosition > 0L }
		assertTrue("/0.ts" in feed.paths)
	}

	private fun updates(): List<HttpUrl> = feed.requests.filter { it.encodedPath == CHANNEL }

	private fun lowLatency(): String = window(tags = CONTROL) + PART + "#EXT-X-PRELOAD-HINT:TYPE=PART,URI=\"second.ts\"\n"

	private companion object {
		const val BAD_REQUEST = 400
		const val THREE_REQUESTS = 3
		const val SEQUENCE = "_HLS_msn"
		const val CONTROL =
			"#EXT-X-SERVER-CONTROL:CAN-BLOCK-RELOAD=YES,CAN-SKIP-UNTIL=24.0,PART-HOLD-BACK=3.0\n#EXT-X-PART-INF:PART-TARGET=1.0"
		const val PART = "#EXT-X-PART:DURATION=1.0,URI=\"first.ts\",INDEPENDENT=YES\n"
	}
}

internal const val CHANNEL = "/channel.m3u8"

internal fun window(
	first: Int = 40,
	tags: String = "",
	count: Int = 4,
): String =
	buildString {
		appendLine("#EXTM3U")
		appendLine("#EXT-X-VERSION:9")
		appendLine("#EXT-X-TARGETDURATION:4")
		appendLine("#EXT-X-MEDIA-SEQUENCE:$first")
		if (tags.isNotEmpty()) appendLine(tags)
		repeat(count) { index -> appendLine("#EXTINF:4.0,\n${first + index}.ts") }
	}

internal class LiveFeed {
	val video = ExoPlayerVideoBackend(ApplicationProvider.getApplicationContext())
	val requests = CopyOnWriteArrayList<HttpUrl>()
	val paths: List<String> get() = requests.map { it.encodedPath }
	private val server = MockWebServer()

	fun sample(url: HttpUrl): MockResponse {
		val kind = if (url.encodedPath.startsWith("/audio/")) "audio" else "video"
		val name = url.pathSegments.last()
		val index = name.removeSuffix(".ts").toInt() % SAMPLE_COUNT
		val resource = requireNotNull(javaClass.getResourceAsStream("/skewed-hls/$kind$index.ts"))
		return MockResponse().setBody(resource.use { Buffer().write(it.readBytes()) })
	}

	fun open(
		path: String = CHANNEL,
		segment: (HttpUrl) -> MockResponse = { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) },
		playlist: (HttpUrl, Int) -> MockResponse,
	) {
		server.dispatcher =
			object : Dispatcher() {
				override fun dispatch(request: RecordedRequest): MockResponse {
					val url = requireNotNull(request.requestUrl)
					requests += url
					if (!url.encodedPath.endsWith(".m3u8")) return segment(url)
					return playlist(url, paths.count { it == url.encodedPath })
				}
			}
		val address = server.url(path).toString()
		command {
			video.load(address, LoadOptions())
			video.play()
		}
	}

	fun command(action: suspend () -> Unit) {
		runBlocking {
			val task = launch(start = CoroutineStart.UNDISPATCHED) { action() }
			await { task.isCompleted }
		}
	}

	// The network threads use real time while the Android handlers use the simulation clock.
	fun await(condition: () -> Boolean) {
		val main = shadowOf(Looper.getMainLooper())
		val ready =
			runBlocking {
				withTimeoutOrNull(TIMEOUT_MS) {
					while (!condition()) {
						main.idleFor(Duration.ofMillis(STEP_MS))
						delay(YIELD_MS)
					}
					true
				}
			}
		assertTrue(ready == true, "Requests: ${requests.take(12)}, state: ${video.state()}")
	}

	fun close() {
		video.release()
		server.shutdown()
	}

	private companion object {
		const val SAMPLE_COUNT = 4
		const val TIMEOUT_MS = 12_000L
		const val STEP_MS = 100L
		const val YIELD_MS = 10L
	}
}
