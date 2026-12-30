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
import kotlinx.coroutines.withTimeout
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.controllers.STALLED_CODE
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.testing.TestItem
import java.io.File
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnownSeekJvmTest {
	private val film = SeekFilm()
	private val ended = AtomicInteger()

	// seek/finish
	@Test
	fun seekingPastTheDurationStopsPlaybackAndAnnouncesTheEndOnce() =
		watching {
			player.time(engine.duration() + 1.0)
			awaitUpTo(WAIT_MS) { ended.get() > 0 }
			assertEquals(1, ended.get(), diagnostic())
			assertEquals(PlayState.PAUSED, player.playState())
		}

	// seek/to-end
	@Test
	fun seekingToTheEndOfAFullyBufferedFilmDoesNotFetchTheLastPieceAgain() =
		watching {
			awaitUpTo(WAIT_MS) { engine.buffered() >= LENGTH - 0.5 }
			assertTrue(engine.buffered() >= LENGTH - 0.5, diagnostic())
			val last = film.count("seg14.ts")
			assertTrue(last > 0)
			player.time(LENGTH)
			awaitUpTo(WAIT_MS) { engine.flag("eof-reached") }
			assertTrue(engine.flag("eof-reached"), diagnostic())
			assertEquals(last, film.count("seg14.ts"))
		}

	// seek/after-end
	@Test
	fun seekingBackFromTheEndPlaysTheOpeningSegmentAgain() =
		watching {
			player.time(LENGTH - 1.0)
			awaitUpTo(WAIT_MS) { ended.get() > 0 }
			assertEquals(1, ended.get(), diagnostic())
			val before = frames.get()
			player.time(0.0)
			player.play()
			awaitUpTo(WAIT_MS) { frames.get() > before && position() in 0.2..1.9 }
			assertTrue(frames.get() > before && position() in 0.2..1.9, diagnostic())
		}

	// seek/abandon-old
	@Test
	fun aLongSeekCanLoadItsTargetWhileTheOldSegmentIsStillBlocked() {
		film.hold = "seg5.ts"
		watching {
			film.awaitHeldPiece()
			player.time(24.0)
			awaitUpTo(WAIT_MS) { film.count("seg12.ts") > 0 }
			assertTrue(film.count("seg12.ts") > 0, diagnostic())
			awaitUpTo(WAIT_MS) { position() in 24.2..26.0 }
			assertTrue(position() in 24.2..26.0, diagnostic())
		}
	}

	// seek/within-buffer
	@Test
	fun seekingInsideTheBufferedPieceKeepsTheNextDownload() {
		film.hold = "seg5.ts"
		watching {
			film.awaitHeldPiece()
			assertTrue(engine.buffered() > 1.0, diagnostic())
			player.time(1.0)
			awaitUpTo(WAIT_MS) { position() in 1.1..1.9 }
			assertTrue(position() in 1.1..1.9, diagnostic())
			film.finishPiece()
			awaitUpTo(WAIT_MS) { engine.buffered() > 12.0 }
			assertTrue(engine.buffered() > 12.0, diagnostic())
			assertEquals(1, film.count("seg5.ts"))
		}
	}

	// seek/range
	@Test
	fun seekingIntoASharedFileRequestsTheBytesForTheTargetSegment() {
		film.useRanges()
		watching(startAt = 24.0) {
			val target = film.byteSpan(5)
			assertTrue(position() >= 24.0 && target !in film.ranges, diagnostic())
			val before = film.ranges.size
			player.time(10.5)
			awaitUpTo(WAIT_MS) { target in film.ranges.drop(before) }
			assertTrue(target in film.ranges.drop(before), "before=$before ranges=${film.ranges}")
		}
	}

	// seek/calendar-alignment
	@Test
	fun switchingBetweenDifferentSequenceNumbersKeepsProgramTime() {
		film.useVariants()
		watching {
			val levels = engine.qualityLevels()
			assertEquals(2, levels.size, engine.describeRenditions())
			awaitUpTo(WAIT_MS) { position() >= 4.5 }
			val before = position()
			assertTrue(before >= 4.5, diagnostic())
			val first = requireNotNull(engine.quality())
			val other = levels.single { it != first }
			val frame = frames.get()
			engine.quality(other)
			awaitUpTo(WAIT_MS) { engine.quality() == other && frames.get() > frame + 2 && !engine.flag("seeking") }
			assertEquals(other, engine.quality())
			assertTrue(frames.get() > frame + 2 && position() in before - 0.5..before + 2.0, "before=$before, ${diagnostic()}")
		}
	}

	// seek/empty-window
	@Test
	fun seekingBeforeTheFirstLiveSegmentArrivesStillAllowsPlayback() {
		film.empty = true
		watching(waitForPicture = false) {
			film.awaitHeldPiece()
			player.time(1.0)
			assertEquals(0, frames.get())
			film.fillWindow()
			awaitPicture()
			assertEquals(0, ended.get())
		}
	}

	// seek/recovery-position
	@Test
	fun aRestoredConnectionResumesPicturesNearTheLostPosition() =
		watching {
			player.time(12.0)
			awaitUpTo(WAIT_MS) { position() in 12.2..14.0 }
			val lostAt = position()
			assertTrue(lostAt in 12.2..14.0, diagnostic())
			val loads = film.count(PLAYLIST)
			assertEquals(PlayState.PLAYING, player.playState())
			backend.disconnect()
			awaitUpTo(WAIT_MS) { failed.get() > 0 }
			assertEquals(1, failed.get(), diagnostic())
			val before = frames.get()
			player.bridge.onNetworkRestored()
			awaitUpTo(WAIT_MS) { film.count(PLAYLIST) > loads && frames.get() > before + 2 }
			assertTrue(film.count(PLAYLIST) > loads && frames.get() > before + 2, diagnostic())
			assertTrue(position() in lostAt - 2.0..lostAt + 2.0, "lost at $lostAt, ${diagnostic()}")
		}

	private fun watching(
		waitForPicture: Boolean = true,
		startAt: Double? = null,
		check: suspend Viewing.() -> Unit,
	) {
		runBlocking {
			val viewing = Viewing(film)
			try {
				withTimeout(25_000L) {
					viewing.player.on(CoreEvents.Ended) { ended.incrementAndGet() }
					if (startAt != null) viewing.player.on(CoreEvents.BeforeLoad) { it.data = it.data.copy(startAt = startAt) }
					viewing.start()
					if (waitForPicture) viewing.awaitPicture()
					viewing.check()
				}
			} finally {
				film.close()
				viewing.player.dispose()
				viewing.engine.release()
			}
		}
	}
}

private class Viewing(
	private val source: SeekFilm,
) : VideoFrameSink {
	val engine = MpvVideoBackend()
	val backend = InterruptibleStream(engine)
	val player = ComposedPlayer(backend, storage = InMemoryStorage())
	val frames = AtomicInteger()
	val failed = AtomicInteger()

	override fun format(
		width: Int,
		height: Int,
	) = Unit

	override fun display(picture: ByteBuffer) {
		frames.incrementAndGet()
	}

	suspend fun start() {
		player.on(CoreEvents.ItemFailed) { failed.incrementAndGet() }
		player.queue(listOf(TestItem("film", url = source.start())))
		player.setup()
		engine.videoFrameSink(this)
		engine.mute()
		player.play()
	}

	fun position(): Double = engine.property("time-pos")?.toDoubleOrNull() ?: -1.0

	fun diagnostic() =
		"time=${position()}, buffered=${engine.buffered()}, frames=$frames, failed=$failed, ${source.requests}"

	suspend fun awaitPicture() {
		awaitUpTo(WAIT_MS) { frames.get() > 0 && position() > 0.0 }
		assertTrue(frames.get() > 0 && position() > 0.0, diagnostic())
	}
}

private class InterruptibleStream(
	private val engine: MpvVideoBackend,
) : MediaBackend by engine {
	private val listeners = CopyOnWriteArrayList<(Any?) -> Unit>()

	override fun on(
		event: String,
		fn: (Any?) -> Unit,
	) {
		if (event == CanonicalBackendEvent.ERROR) listeners += fn
		engine.on(event, fn)
	}

	override fun off(
		event: String,
		fn: (Any?) -> Unit,
	) {
		listeners.remove(fn)
		engine.off(event, fn)
	}

	fun disconnect() {
		val outage = EngineFailure(STALLED_CODE, 0, ReasonCode.NETWORK_UNREACHABLE).apply { isFinal = true }
		listeners.forEach { it(outage) }
		engine.stop()
	}
}

private class SeekFilm {
	private val folder = File("src/appleTest/streams")
	private val playlist = folder.resolve("vod.m3u8").readText().replace("\r", "")
	private val pieces = playlist.lines().filter { it.endsWith(".ts") }.associateWith { folder.resolve(it).readBytes() }
	private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
	private val held = AtomicReference<HttpExchange>()
	private val manifests = mutableMapOf(PLAYLIST to playlist)
	private val shared by lazy { pieces.values.reduce { bytes, piece -> bytes + ByteArray(PADDING) + piece } }
	val requests = CopyOnWriteArrayList<String>()
	val ranges = CopyOnWriteArrayList<String>()

	@Volatile var empty = false

	@Volatile var hold: String? = null

	fun start(): String {
		server.createContext("/") { exchange -> serve(exchange) }
		server.start()
		return "http://127.0.0.1:${server.address.port}/$PLAYLIST"
	}

	fun close() {
		held.getAndSet(null)?.close()
		server.stop(0)
	}

	fun count(name: String): Int = requests.count { it == name }

	suspend fun awaitHeldPiece() {
		awaitUpTo(WAIT_MS) { held.get() != null }
		assertTrue(held.get() != null, requests.toString())
	}

	fun finishPiece() {
		val exchange = checkNotNull(held.getAndSet(null))
		hold = null
		exchange.answer(pieces.getValue(exchange.requestURI.path.removePrefix("/")))
	}

	fun fillWindow() {
		empty = false
		checkNotNull(held.getAndSet(null)).answer(playlist.encodeToByteArray())
	}

	fun byteSpan(index: Int): String {
		val start = pieces.values.take(index).sumOf { it.size + PADDING }
		return "bytes=$start-${start + pieces.values.elementAt(index).size - 1}"
	}

	fun useRanges() {
		manifests[PLAYLIST] =
			buildString {
				appendLine("#EXTM3U")
				appendLine("#EXT-X-VERSION:4")
				appendLine("#EXT-X-TARGETDURATION:2")
				var offset = 0
				for (piece in pieces.values) {
					appendLine("#EXTINF:2,")
					appendLine("#EXT-X-BYTERANGE:${piece.size}@$offset")
					appendLine(SHARED)
					offset += piece.size + PADDING
				}
				appendLine("#EXT-X-ENDLIST")
			}
	}

	fun useVariants() {
		manifests[PLAYLIST] =
			"#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=200000,RESOLUTION=320x180\nlow.m3u8\n" +
			"#EXT-X-STREAM-INF:BANDWIDTH=400000,RESOLUTION=640x360\nhigh.m3u8\n"
		val timed = playlist.replaceFirst("#EXTINF", "#EXT-X-PROGRAM-DATE-TIME:2025-01-01T10:00:00Z\n#EXTINF")
		manifests["low.m3u8"] = timed
		manifests["high.m3u8"] = timed.replace("MEDIA-SEQUENCE:0", "MEDIA-SEQUENCE:700")
	}

	private fun serve(exchange: HttpExchange) {
		val path = exchange.requestURI.path.removePrefix("/")
		val manifest = if (empty) "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:0\n" else manifests[path]
		requests += path
		when {
			empty && count(PLAYLIST) == 2 && held.compareAndSet(null, exchange) -> Unit
			path == hold && held.compareAndSet(null, exchange) -> Unit
			path == SHARED -> serveRange(exchange)
			manifest != null -> exchange.answer(manifest.encodeToByteArray())
			path in pieces -> exchange.answer(pieces.getValue(path))
			else -> {
				exchange.sendResponseHeaders(404, -1)
				exchange.close()
			}
		}
	}

	private fun serveRange(exchange: HttpExchange) {
		val range = exchange.requestHeaders.getFirst("Range") ?: return exchange.answer(shared)
		ranges += range
		val start = range.substringAfter("bytes=").substringBefore('-').toInt()
		val end = range.substringAfter('-').toIntOrNull()?.coerceAtMost(shared.lastIndex) ?: shared.lastIndex
		exchange.responseHeaders.set("Content-Range", "bytes $start-$end/${shared.size}")
		exchange.answer(shared.copyOfRange(start, end + 1), 206)
	}

	private fun HttpExchange.answer(
		bytes: ByteArray,
		status: Int = 200,
	) {
		sendResponseHeaders(status, bytes.size.toLong())
		responseBody.use { it.write(bytes) }
	}
}

private const val WAIT_MS = 6_000L
private const val LENGTH = 30.0
private const val PLAYLIST = "film.m3u8"
private const val SHARED = "film.ts"
private const val PADDING = 188
