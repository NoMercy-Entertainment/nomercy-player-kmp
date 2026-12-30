// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import java.io.File
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val INDEX_PATH = "/film.m3u8"
private const val START_PATH = "/seg0.ts"
private const val NEXT_PATH = "/seg1.ts"
private const val END_PATH = "/seg2.ts"
private const val GAP = "#EXT-X-GAP\n"
private const val HEADER = "#EXTM3U\n#EXT-X-VERSION:6\n#EXT-X-TARGETDURATION:2\n"

class KnownSegmentPlaybackJvmTest : VideoFrameSink {
	private val requests = CopyOnWriteArrayList<String>()
	private val frames = CopyOnWriteArrayList<Double>()
	private val waits = CopyOnWriteArrayList<Double>()
	private val failures = CopyOnWriteArrayList<String>()
	private val outcomes = CopyOnWriteArrayList<String>()
	private val engine = MpvVideoBackend()

	override fun format(
		width: Int,
		height: Int,
	) = Unit

	override fun display(picture: ByteBuffer) {
		frames += engine.currentTime()
	}

	private fun film(gap: String = ""): String =
		HEADER +
			listOf(START_PATH, NEXT_PATH, END_PATH).joinToString("") { path ->
				(if (path == gap) GAP else "") + "#EXTINF:2,\n$path\n"
			} + "#EXT-X-ENDLIST\n"

	private fun serve(
		exchange: HttpExchange,
		playlist: String,
		failureStatus: Int,
		segment: (String) -> ByteArray?,
	) {
		val path = exchange.requestURI.path
		requests += path
		val body =
			when (path) {
				INDEX_PATH -> playlist.encodeToByteArray()
				START_PATH, NEXT_PATH, END_PATH -> segment(path)
				else -> null
			}
		if (body == null) {
			exchange.sendResponseHeaders(failureStatus, -1)
			exchange.close()
			return
		}
		exchange.sendResponseHeaders(200, body.size.toLong())
		exchange.responseBody.use { it.write(body) }
	}

	private fun piece(path: String): ByteArray = File("src/appleTest/streams$path").readBytes()

	private fun play(
		playlist: String = film(),
		failureStatus: Int = 404,
		segment: (String) -> ByteArray? = ::piece,
	) = runBlocking {
		val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/") { serve(it, playlist, failureStatus, segment) }
		server.start()
		val player = ComposedPlayer(engine, storage = InMemoryStorage())
		try {
			player.on(CoreEvents.Ended) { outcomes += "ended" }
			player.on(CoreEvents.Error) { outcomes += it.code }
			player.on(CoreEvents.Warning) { failures += it.code }
			engine.on(CanonicalBackendEvent.WAITING) { waits += engine.currentTime() }
			player.setup()
			engine.videoFrameSink(this@KnownSegmentPlaybackJvmTest)
			engine.mute()
			engine.load("http://127.0.0.1:${server.address.port}$INDEX_PATH", LoadOptions(autoplay = true))
			awaitUpTo(20_000) { outcomes.isNotEmpty() }
			assertEquals(listOf("ended"), outcomes.toList(), "$requests $failures")
			assertTrue(frames.any { it > 5.0 }, "Last frame ${frames.lastOrNull()}, requests $requests")
		} finally {
			server.stop(0)
			player.dispose()
			engine.release()
		}
	}

	// line/end-reserve
	@Test
	fun aFullyLoadedFilmNeverWaitsForMoreDataInItsLastSecond() {
		play()
		assertTrue(waits.none { it >= 5.0 }, "Waiting at $waits")
	}

	// line/buffer-hole
	@Test
	fun playbackCrossesAShortGapBetweenPicturesWithoutASeek() {
		// End the first piece on a transport packet boundary before its last pictures.
		play { path -> if (path == START_PATH) piece(path).copyOf(88 * 188) else piece(path) }
		assertTrue(frames.any { it in 1.0..1.7 })
		assertTrue(frames.any { it in 2.0..2.5 })
	}

	// line/declared-gap
	@Test
	fun aDeclaredGapIsSkippedWithoutDownloadingTheMissingPieceAgain() {
		play(film(NEXT_PATH)) { path -> if (path == NEXT_PATH) null else piece(path) }
		assertTrue(frames.any { it < 2.0 })
		assertTrue(requests.count { it == NEXT_PATH } <= 1, requests.toString())
	}

	// line/initial-gap
	@Test
	fun playbackStartsOnTheFirstAvailablePictureAfterALeadingGap() {
		play(film(START_PATH)) { path -> if (path == START_PATH) null else piece(path) }
		assertTrue(frames.first() in 2.0..2.5, "First frame ${frames.first()}")
	}

	// line/lost-segment
	@Test
	fun aPieceThatReturnsOnRetryPlaysBeforeTheNextOne() {
		play(failureStatus = 503) { path ->
			if (path == NEXT_PATH && requests.count { it == NEXT_PATH } == 1) null else piece(path)
		}
		assertEquals(2, requests.count { it == NEXT_PATH }, requests.toString())
		assertTrue(frames.any { it in 2.5..3.5 })
		assertTrue(failures.none { it == "core:stream/media-absent" }, failures.toString())
	}
}
