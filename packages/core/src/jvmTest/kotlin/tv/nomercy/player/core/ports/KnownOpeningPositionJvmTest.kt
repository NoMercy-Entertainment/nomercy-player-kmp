// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlinx.coroutines.CompletableDeferred
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class PictureCounter : VideoFrameSink {
	val count = AtomicInteger()

	override fun format(
		width: Int,
		height: Int,
	) = Unit

	override fun display(picture: ByteBuffer) {
		if (picture.hasRemaining()) count.incrementAndGet()
	}
}

class KnownOpeningPositionJvmTest {
	private suspend fun LocalPlaylist.pausedAt(
		target: Double,
		options: LoadOptions,
	) {
		val ready = CompletableDeferred<Unit>()
		val starts = CopyOnWriteArrayList<Unit>()
		engine.on(CanonicalBackendEvent.CAN_PLAY) { ready.complete(Unit) }
		engine.on(CanonicalBackendEvent.PLAYING) { starts += Unit }
		open(options = options)
		ready.await()
		awaitUpTo(3_000) { engine.property("time-pos")?.toDoubleOrNull() != null }
		assertEquals(target, engine.currentTime(), 0.25)
		assertTrue(engine.flag("pause"))
		assertEquals(emptyList(), starts.toList())
	}

	// start/deferred-position
	@Test
	fun theRequestedPositionIsVisibleAfterMetadataWithoutStartingPlayback() =
		playlistTest {
			pausedAt(12.0, LoadOptions(startPositionMs = 12_000))
		}

	// start/preload-idle
	@Test
	fun aSilentOpenFetchesSegmentsAndHoldsTheClockUntilPlay() =
		playlistTest {
			pausedAt(0.0, LoadOptions())
			awaitUpTo(3_000) { "/seg1.ts" in requests }
			assertTrue("/seg0.ts" in requests && "/seg1.ts" in requests, requests.toString())
			assertEquals(0.0, engine.currentTime(), 0.1)
			engine.play()
			expectPlayback()
		}

	// start/launch-offset
	@Test
	fun aSharedLinkWithATimeFragmentStartsAtThatPassage() =
		playlistTest {
			open("${LocalPlaylist.MOVIE}#t=12")
			expectPlayback()
			assertEquals(12.0, engine.currentTime(), 0.5)
		}

	// start/muted
	@Test
	fun mutedAutoplayRendersMovingVideoWithTheAudioOutputMuted() =
		playlistTest {
			val picture = PictureCounter()
			engine.videoFrameSink(picture)
			val sound = CopyOnWriteArrayList<Boolean>()
			engine.on(CanonicalBackendEvent.PLAYING) { sound += engine.flag("mute") }
			open()
			awaitUpTo(8_000) { picture.count.get() > 2 && engine.currentTime() > 0.25 }
			assertTrue(picture.count.get() > 2)
			assertTrue(engine.currentTime() > 0.25)
			assertTrue(engine.audioTracks().isNotEmpty())
			assertEquals(listOf(true), sound.toList())
			assertTrue(engine.flag("mute"))
		}

	// start/retained-view
	@Test
	fun theSameAppSurfaceReceivesFramesFromTheNextMovie() =
		playlistTest {
			val picture = PictureCounter()
			engine.videoFrameSink(picture)
			open()
			awaitUpTo(8_000) { picture.count.get() > 1 }
			assertTrue(picture.count.get() > 1)
			serve("/next.m3u8", movie)
			open("/next.m3u8")
			awaitUpTo(8_000) { engine.property("path")?.endsWith("/next.m3u8") == true }
			assertTrue(engine.property("path").orEmpty().endsWith("/next.m3u8"))
			val before = picture.count.get()
			awaitUpTo(8_000) { picture.count.get() > before + 1 }
			assertTrue(picture.count.get() > before + 1)
		}

	private fun LocalPlaylist.withHint(
		body: String,
		seconds: Int,
	) {
		val hint = "#EXT-X-START:TIME-OFFSET=$seconds,PRECISE=YES"
		serve(LocalPlaylist.MOVIE, body.replace("#EXTM3U", "#EXTM3U\n$hint"))
	}

	// start/playlist-offset
	@Test
	fun thePlaylistChoosesTheStartUnlessTheAppSpecifiesOne() =
		playlistTest {
			withHint(movie, 8)
			pausedAt(14.0, LoadOptions(startPositionMs = 14_000))
			pausedAt(8.0, LoadOptions())
		}

	private suspend fun LocalPlaylist.firstSegment(): Int {
		open()
		expectPlayback()
		assertTrue(engine.isLive())
		val segment = requests.first { it.endsWith(".ts") }
		return segment.substringAfter("seg").substringBefore(".ts").toInt()
	}

	// start/live-edge
	@Test
	fun liveAutoplayStartsNearTheSafeEndOfTheWindow() =
		playlistTest {
			serve(LocalPlaylist.MOVIE, live())
			val first = firstSegment()
			assertTrue(first in 11..13, "First segment was $first of 0..14")
		}

	// start/negative-offset
	@Test
	fun aNegativePlaylistOffsetCountsBackFromTheLiveEdge() =
		playlistTest {
			withHint(live(), -16)
			assertEquals(7, firstSegment())
		}
}
