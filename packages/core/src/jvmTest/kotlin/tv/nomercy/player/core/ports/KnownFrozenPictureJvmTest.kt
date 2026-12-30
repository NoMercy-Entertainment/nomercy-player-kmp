// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.VideoCodec
import tv.nomercy.player.core.device.VideoFacts
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.testing.TestItem
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FROZEN = "https://example.com/frozen.ts"
private const val WORKING = "https://example.com/working.ts"

class KnownFrozenPictureJvmTest : VideoFrameSink {
	private val frames = CopyOnWriteArrayList<Double>()
	private val loads = mutableListOf<Pair<String, Long>>()
	private val errors = mutableListOf<ReasonCode?>()
	private val decoder by lazy { MpvVideoBackend() }

	// The first source has stopped delivering pictures. Only the replacement has a working decoder.
	private val backend =
		object : FakeVideoBackend() {
			override fun buffered(): Double = 21.0

			override suspend fun load(
				url: String,
				opts: LoadOptions,
			) {
				loads += url to opts.startPositionMs
				super.load(url, opts)
				if (url == WORKING) {
					decoder.videoFrameSink(this@KnownFrozenPictureJvmTest)
					decoder.mute()
					decoder.load(File("src/appleTest/streams/vod.m3u8").absolutePath, opts)
				}
			}
		}

	override fun format(
		width: Int,
		height: Int,
	) = Unit

	override fun display(picture: ByteBuffer) {
		frames += decoder.currentTime()
	}

	private suspend fun TestScope.freeze(item: PlaylistItem): ComposedPlayer {
		val player = ComposedPlayer(backend, video = backend, storage = InMemoryStorage(), scope = backgroundScope)
		player.on(CoreEvents.Error) { errors += it.reason }
		player.setup()
		player.load(item)
		player.play()
		backend.fire(CanonicalBackendEvent.FIRST_FRAME_RENDERED)
		backend.tick(1.0)
		assertEquals(PlayState.PLAYING, player.playState())
		assertEquals(listOf(FROZEN to 0L), loads)
		val properties = mapOf("time-pos" to "1", "demuxer-cache-duration" to "20", "pause" to "no")
		val watching = MpvWatching(properties::get, { true }, backend::fire)
		repeat(15) { second -> watching.look(second * 1_000L) }
		testScheduler.runCurrent()
		return player
	}

	// errors/frozen-clock
	@Test
	fun aFrozenClockOnASingleFilmReachesTheAppAsADecodingFailure() =
		runTest {
			freeze(TestItem("film", FROZEN))
			assertEquals(listOf<ReasonCode?>(ReasonCode.MEASURED_DECODE_ERROR), errors)
		}

	// line/stuck-buffered
	@Test
	fun aFrozenBufferedPictureResumesOnTheOtherVersionWithoutAViewerSeek() =
		runTest {
			val versions =
				listOf(
					SourceVersion("v:0", FROZEN, SourceContainer.TS, video = VideoFacts(VideoCodec.H264, 320, 180)),
					SourceVersion("v:1", WORKING, SourceContainer.TS, video = VideoFacts(VideoCodec.H264, 160, 90)),
				)
			val item =
				object : PlaylistItem by TestItem("film", "") {
					override val offer = SourceOffer("offer", versions, emptyList())
				}
			try {
				freeze(item)
				assertEquals(listOf(FROZEN to 0L, WORKING to 1_000L), loads)
				withContext(Dispatchers.Default) { awaitUpTo(8_000) { frames.any { it > 2.0 } } }
				assertTrue(frames.any { it in 1.0..1.6 }, frames.toString())
				assertTrue(frames.last() > 2.0, frames.toString())
				assertEquals(emptyList(), errors)
			} finally {
				decoder.release()
			}
		}
}
