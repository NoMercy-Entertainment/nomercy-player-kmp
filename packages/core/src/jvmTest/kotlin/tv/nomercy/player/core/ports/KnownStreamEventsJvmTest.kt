// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import java.io.File
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnownStreamEventsJvmTest : VideoFrameSink {
	private val frames = AtomicInteger()
	private val clears = AtomicInteger()
	private val streams = File("src/appleTest/streams")

	override fun format(
		width: Int,
		height: Int,
	) = Unit

	override fun display(picture: ByteBuffer) {
		frames.incrementAndGet()
	}

	override fun clear() {
		clears.incrementAndGet()
	}

	private fun mutedEngine(): MpvVideoBackend =
		MpvVideoBackend().apply {
			mute()
			videoFrameSink(this@KnownStreamEventsJvmTest)
		}

	// lifetime/other-owner
	@Test
	fun releasingTheOldEngineLeavesTheNextFilmDrawingOnTheSharedSurface() =
		runBlocking {
			val first = mutedEngine()
			val next = mutedEngine()
			try {
				first.load(streams.resolve("seg0.ts").absolutePath, LoadOptions(autoplay = true))
				awaitUpTo(8_000) { frames.get() > 0 }
				assertTrue(frames.get() > 0)
				first.stop()
				val before = frames.get()
				next.load(streams.resolve("vod.m3u8").absolutePath, LoadOptions(autoplay = true))
				awaitUpTo(8_000) { frames.get() > before && next.currentTime() > 0.0 }
				assertTrue(frames.get() > before)
				val drawn = frames.get()
				val position = next.currentTime()
				val blanked = clears.get()

				first.release()
				awaitUpTo(8_000) { frames.get() > drawn && next.currentTime() > position }

				assertEquals(blanked, clears.get())
				assertTrue(frames.get() > drawn)
				assertTrue(next.currentTime() > position)
			} finally {
				next.release()
				first.release()
			}
		}

	// events-and-options/load-order
	@Test
	fun theAppReceivesThePlaylistThenEachSegmentInPlaybackOrder() =
		runBlocking {
			val engine = mutedEngine()
			val player = ComposedPlayer(backend = engine, storage = InMemoryStorage())
			val received = CopyOnWriteArrayList<String>()
			val served = CopyOnWriteArrayList<String>()
			val server = serve(served)
			try {
				player.on(CoreEvents.StreamManifestLoaded) { received += it.url.substringAfterLast('/') }
				player.on(CoreEvents.StreamFragmentLoaded) { received += it.url.substringAfterLast('/') }
				player.setup()
				engine.load("http://127.0.0.1:${server.address.port}/vod.m3u8", LoadOptions(autoplay = true))
				awaitUpTo(12_000) { engine.currentTime() > 2.5 && frames.get() > 0 }

				val expected = listOf("vod.m3u8", "seg0.ts", "seg1.ts")
				assertTrue(served.containsAll(expected), served.toString())
				assertTrue(engine.currentTime() > 2.5)
				assertEquals(expected, received.take(3))
			} finally {
				server.stop(0)
				player.dispose()
			}
		}

	private fun serve(served: MutableList<String>): HttpServer {
		val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/") { exchange ->
			val name = exchange.requestURI.path.substringAfterLast('/')
			val body = streams.resolve(name).readBytes()
			exchange.sendResponseHeaders(200, body.size.toLong())
			exchange.responseBody.use { it.write(body) }
			served += name
		}
		server.start()
		return server
	}
}
