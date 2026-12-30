// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tv.nomercy.player.core.device.ReasonCode
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** mpv says "loading failed" for every fault. Its log lines say which one it was. */
class MpvNamesTheFaultTest {
	// The lines below are what our libmpv 0.42.0 logged against a real server.
	@Test
	fun anHttpStatusInTheLogIsTheReason() {
		assertEquals(FORBIDDEN_LINE, ffmpeg(FORBIDDEN_LINE)?.line)
		assertEquals(FORBIDDEN, ffmpeg(FORBIDDEN_LINE)?.httpStatus)
		assertEquals(ReasonCode.ACCESS_DENIED, ffmpeg(FORBIDDEN_LINE)?.reason)
		assertEquals(ReasonCode.SERVER_BUSY, ffmpeg("http: HTTP error 429 Too Many Requests")?.reason)
		assertEquals(ReasonCode.SOURCE_MISSING, ffmpeg("http: HTTP error 404 Not Found")?.reason)
	}

	@Test
	fun curlNamesTheRefusal() {
		val refused = causeOfMpvLog("curl", CURL_FORBIDDEN)
		assertEquals(FORBIDDEN, refused?.httpStatus)
		assertEquals(ReasonCode.ACCESS_DENIED, refused?.reason)
		assertEquals(CURL_FORBIDDEN, refused?.line)
	}

	@Test
	fun curlNamesAnUnknownHost() {
		val missing = causeOfMpvLog("curl", "error: Could not resolve hostname")
		assertEquals(ReasonCode.NETWORK_UNREACHABLE, missing?.reason)
	}

	@Test
	fun aRefusedCertificateAndAnUnknownHostReadAsOnTheOtherEngines() {
		assertEquals(ReasonCode.NETWORK_UNREACHABLE, ffmpeg("tls: Creating security context failed (0x80090325)")?.reason)
		assertEquals(ReasonCode.NETWORK_UNREACHABLE, ffmpeg("tcp: Failed to resolve hostname films.invalid")?.reason)
	}

	@Test
	fun aLineThatNamesNoFaultGivesNoReason() {
		assertNull(causeOfMpvLog("stream", "Failed to open http://films.test/a.mp4?token=abc."))
		assertNull(ffmpeg("h264: co located POCs unavailable"))
	}

	private fun ffmpeg(line: String): MpvLogCause? = causeOfMpvLog("ffmpeg", line)

	@Test
	fun aFailureWithoutALineIsAskedOnceAndNamed() {
		var asked = 0
		var sentHeader: String? = null
		val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/") { exchange ->
			asked++
			sentHeader = exchange.requestHeaders.getFirst("Authorization")
			val path: String = exchange.requestURI.path
			if (path == LOOP) exchange.responseHeaders.add("Location", LOOP)
			val status: Int = mapOf(LOGIN to 401, LOOP to 302)[path] ?: 200
			exchange.sendResponseHeaders(status, -1)
			exchange.close()
		}
		server.start()
		val base = "http://127.0.0.1:${server.address.port}"
		try {
			val refused: MpvLogCause? = probeMpvCause("$base$LOGIN", mapOf("Authorization" to "Bearer x"))
			assertEquals(ReasonCode.ACCESS_DENIED to 401, refused?.reason to refused?.httpStatus)
			assertEquals(1 to "Bearer x", asked to sentHeader)
			assertEquals(ReasonCode.SERVER_ERROR, probeMpvCause("$base$LOOP", emptyMap())?.reason)
			assertNull(probeMpvCause("$base/film.mp4", emptyMap()), "an answer that is fine explains nothing")
			assertNull(probeMpvCause("/films/a.mp4", emptyMap()), "a file is not asked")
		} finally {
			server.stop(0)
		}
		val closed: MpvLogCause? = probeMpvCause("$base$LOGIN", emptyMap())
		assertEquals(ReasonCode.NETWORK_UNREACHABLE, closed?.reason)
	}

	@Test
	fun theEngineEndsAFileTheServerRefusesWithThatReason() {
		assumeLibMpv()

		val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/") { exchange ->
			exchange.sendResponseHeaders(FORBIDDEN, -1)
			exchange.close()
		}
		server.start()
		try {
			val failure = failureOf("http://127.0.0.1:${server.address.port}/a.mp4?token=abc")

			assertEquals(ReasonCode.ACCESS_DENIED, failure.reason)
			assertEquals(FORBIDDEN, failure.httpStatus)
			val line = failure.facts?.platform?.text
			assertTrue(line == FORBIDDEN_LINE || line == CURL_FORBIDDEN, "Expected mpv's own refusal, got $line")
		} finally {
			server.stop(0)
		}
	}

	private fun failureOf(url: String): EngineFailure =
		runBlocking {
			val engine = MpvVideoBackend()
			val failure = CompletableDeferred<EngineFailure>()
			try {
				engine.on(CanonicalBackendEvent.ERROR) { if (it is EngineFailure) failure.complete(it) }
				engine.load(url, LoadOptions(autoplay = true))
				withTimeout(BUDGET_MS) { failure.await() }
			} finally {
				engine.release()
			}
		}

	private companion object {
		const val FORBIDDEN: Int = 403
		const val LOGIN: String = "/login"
		const val LOOP: String = "/loop"
		const val FORBIDDEN_LINE: String = "http: HTTP error 403 Forbidden"
		const val CURL_FORBIDDEN: String = "HTTP error 403"
		const val BUDGET_MS: Long = 30_000
	}
}
