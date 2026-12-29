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
import tv.nomercy.player.core.events.StreamManifestLoadedPayload
import java.io.File
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * libmpv against playlists served here, cut from one HLS stream.
 *
 * `-Dnomercy.mpv.live=<dir holding vod.m3u8 and its segments>`; skipped without it or without libmpv.
 */
class MpvLiveStreamTest {
	private var server: HttpServer? = null
	private var backend: MpvVideoBackend? = null
	private val manifests = CopyOnWriteArrayList<String>()

	@Volatile private var playlist: String = ""

	@AfterTest
	fun close() {
		backend?.release()
		server?.stop(0)
	}

	@Test
	fun aSlidingWindowIsLiveUntilItEnds() {
		val film: File = stream()
		playlist = cut(film, type = "", ended = false)
		val engine: MpvVideoBackend = playing(film)

		assertTrue(within(SECONDS) { engine.isLive() }, "a window without an end is live")

		playlist = cut(film, type = "", ended = true)

		assertTrue(within(SECONDS) { !engine.isLive() }, "an ended window is not live")
	}

	@Test
	fun aGrowingPlaylistIsOpen() {
		val film: File = stream()
		playlist = cut(film, type = "EVENT", ended = false)

		val engine: MpvVideoBackend = playing(film)

		assertTrue(within(SECONDS) { engine.isLive() })
	}

	@Test
	fun aLiveStreamBuffersAsFarAheadAsAsked() {
		val film: File = stream()
		playlist = cut(film, type = "EVENT", ended = false)
		val engine: MpvVideoBackend = playing(film)

		assertTrue(within(SECONDS) { engine.property("cache-secs")?.toDoubleOrNull() == 12.0 })
	}

	@Test
	fun nativeHlsPublishesTheManifestAndBecomesPlayable() {
		val film = stream()
		playlist = film.resolve("vod.m3u8").readText()
		val duration = CompletableDeferred<Double>()
		val playback = CompletableDeferred<Unit>()
		playing(
			film,
			connect = { engine ->
				engine.on(CanonicalBackendEvent.LOADED_METADATA) { duration.complete(engine.duration()) }
				engine.on(CanonicalBackendEvent.PLAYING) { playback.complete(Unit) }
			},
		)

		runBlocking {
			withTimeout(12_000L) {
				assertTrue(duration.await() > 0.0)
				playback.await()
			}
			val address = "http://127.0.0.1:${requireNotNull(server).address.port}/live.m3u8"

			assertEquals(listOf(address), manifests)
		}
	}

	@Test
	fun aLocalHlsFileAlsoReportsItsManifestAtMetadata() {
		val address = stream().resolve("vod.m3u8").absolutePath
		val engine = mutedEngine()
		val loaded = CompletableDeferred<Unit>()
		engine.on(CanonicalBackendEvent.LOADED_METADATA) { loaded.complete(Unit) }

		runBlocking {
			engine.load(address, LoadOptions())
			withTimeout(12_000L) { loaded.await() }
		}

		assertEquals(listOf(address), manifests)
	}

	@Test
	fun failureToFetchVideoIsReportedWhileAudioSegmentsCanBeRead() {
		assumeLibMpv()
		val film = File(assumedProperty("nomercy.mpv.split"))
		playlist = film.resolve("master.m3u8").readText()
		val missing =
			film
				.resolve("video.m3u8")
				.readLines()
				.filter { it.endsWith(".ts") }
				.drop(1)
		val served = CopyOnWriteArrayList<String>()
		val failures = CopyOnWriteArrayList<EngineFailure>()
		val lost = CopyOnWriteArrayList<SkippedPiece>()
		val engine =
			playing(
				film,
				connect = { player ->
					player.videoFrameSink(Picture)
					player.on(CanonicalBackendEvent.ERROR) { if (it is EngineFailure) failures += it }
					player.on(CanonicalBackendEvent.SOURCE_PIECE_LOST) { if (it is SkippedPiece) lost += it }
				},
				statusFor = { name ->
					served += name
					if (name in missing) NOT_FOUND else OK
				},
			)

		runBlocking { awaitUpTo(24_000L) { failures.isNotEmpty() } }
		assertTrue("audio0.ts" in served, served.toString())
		assertTrue(served.any { it in missing }, served.toString())
		assertEquals(1, failures.size, "$served, skipped $lost, time ${engine.currentTime()}")
		assertEquals(2, lost.size)
		assertEquals(NOT_FOUND, failures.single().httpStatus)
		assertEquals(ReasonCode.SOURCE_MISSING, failures.single().reason)
	}

	private object Picture : VideoFrameSink {
		override fun format(
			width: Int,
			height: Int,
		): Unit = Unit

		override fun display(picture: ByteBuffer): Unit = Unit
	}

	@Test
	fun aFilmIsNeverLive() {
		val film: File = stream()
		playlist = film.resolve("vod.m3u8").readText()
		val said: MutableList<Boolean> = mutableListOf()

		val engine: MpvVideoBackend = playing(film) { said += it }

		assertTrue(within(SECONDS) { engine.duration() > 0.0 })
		within(SETTLE_SECONDS) { engine.isLive() }
		assertEquals(emptyList(), said)
	}

	private fun stream(): File {
		assumeLibMpv()

		return File(assumedProperty("nomercy.mpv.live"))
	}

	// The first six segments, as a server that is still writing would offer them.
	private fun cut(
		film: File,
		type: String,
		ended: Boolean,
	): String {
		val lines: List<String> = film.resolve("vod.m3u8").readLines()
		val head: List<String> = lines.takeWhile { !it.startsWith("#EXTINF") }.filterNot { "PLAYLIST-TYPE" in it }
		val body: List<String> = lines.drop(lines.indexOfFirst { it.startsWith("#EXTINF") }).take(OPEN_SEGMENTS * 2)
		val kind: List<String> = if (type.isEmpty()) emptyList() else listOf("#EXT-X-PLAYLIST-TYPE:$type")
		val end: List<String> = if (ended) listOf("#EXT-X-ENDLIST") else emptyList()

		return (head + kind + body + end).joinToString("\n", postfix = "\n")
	}

	private fun mutedEngine(): MpvVideoBackend {
		val engine = MpvVideoBackend()
		backend = engine
		engine.mute()
		engine.on(CanonicalBackendEvent.MANIFEST_LOADED) { payload ->
			if (payload is StreamManifestLoadedPayload) manifests += payload.url
		}
		return engine
	}

	private fun playing(
		film: File,
		connect: (MpvVideoBackend) -> Unit = {},
		statusFor: (String) -> Int = { OK },
		heard: (Boolean) -> Unit = {},
	): MpvVideoBackend {
		val local: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		local.createContext("/") { exchange ->
			val name: String = exchange.requestURI.path.removePrefix("/")
			val status = statusFor(name)
			if (status != OK) {
				exchange.sendResponseHeaders(status, -1)
				exchange.close()
			} else {
				val body = if (name == "live.m3u8") playlist.toByteArray() else film.resolve(name).readBytes()
				exchange.sendResponseHeaders(OK, body.size.toLong())
				exchange.responseBody.use { it.write(body) }
			}
		}
		local.start()
		server = local

		val engine = mutedEngine()
		connect(engine)
		engine.on(CanonicalBackendEvent.LIVE) { heard(engine.isLive()) }
		runBlocking {
			engine.load("http://127.0.0.1:${local.address.port}/live.m3u8", LoadOptions(autoplay = true))
		}

		return engine
	}

	private fun within(
		seconds: Int,
		done: () -> Boolean,
	): Boolean {
		val until: Long = System.nanoTime() + seconds * NANOS
		while (System.nanoTime() < until) {
			if (done()) return true
			Thread.sleep(PAUSE_MILLIS)
		}

		return false
	}

	private companion object {
		private const val OPEN_SEGMENTS = 6
		private const val SECONDS = 12
		private const val SETTLE_SECONDS = 3
		private const val PAUSE_MILLIS = 100L
		private const val NANOS = 1_000_000_000L
		private const val OK = 200
		private const val NOT_FOUND = 404
	}
}
