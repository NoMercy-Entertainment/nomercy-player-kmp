// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.ports.engines.MpvVideoEngineProvider
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** mpv says "loading failed" for every fault. Its log lines say which one it was. */
class MpvNamesTheFaultTest {
	// The lines below are what our libmpv 0.42.0 logged against a real server.
	@Test
	fun anHttpStatusInTheLogIsTheReason() {
		assertEquals(FORBIDDEN, ffmpeg(FORBIDDEN_LINE)?.httpStatus)
		assertEquals(ReasonCode.ACCESS_DENIED, ffmpeg(FORBIDDEN_LINE)?.reason)
		assertEquals(ReasonCode.SERVER_BUSY, ffmpeg("http: HTTP error 429 Too Many Requests")?.reason)
		assertEquals(ReasonCode.SOURCE_MISSING, ffmpeg("http: HTTP error 404 Not Found")?.reason)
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
		val why: String? = MpvVideoEngineProvider.whyUnavailable()
		if (why != null) return println("SKIPPED: libmpv unavailable - $why")

		val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/") { exchange ->
			exchange.sendResponseHeaders(FORBIDDEN, -1)
			exchange.close()
		}
		server.start()
		try {
			val failure: EngineFailure? = failureOf("http://127.0.0.1:${server.address.port}/a.mp4?token=abc")

			assertEquals(ReasonCode.ACCESS_DENIED, failure?.reason)
			assertEquals(FORBIDDEN, failure?.httpStatus)
			assertEquals(FORBIDDEN_LINE, failure?.facts?.platform?.text)
		} finally {
			server.stop(0)
		}
	}

	private fun failureOf(url: String): EngineFailure? =
		runBlocking {
			val engine = MpvVideoBackend()
			var failure: EngineFailure? = null
			try {
				engine.on(CanonicalBackendEvent.ERROR) { payload -> failure = payload as? EngineFailure }
				engine.load(url, LoadOptions(autoplay = true))

				val deadline: Long = System.currentTimeMillis() + BUDGET_MS
				while (failure == null && System.currentTimeMillis() < deadline) delay(POLL_MS)
			} finally {
				engine.release()
			}

			failure
		}

	private companion object {
		const val FORBIDDEN: Int = 403
		const val LOGIN: String = "/login"
		const val LOOP: String = "/loop"
		const val FORBIDDEN_LINE: String = "http: HTTP error 403 Forbidden"
		const val BUDGET_MS: Long = 30_000
		const val POLL_MS: Long = 50
	}
}
