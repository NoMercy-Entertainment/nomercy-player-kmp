// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val TARGET = "film8.ts"
private const val GAP = "film4.ts"
private const val RETAIN = "demuxer-max-back-bytes"

class RestStreamSeekJvmTest {
	// seek/paused-target
	@Test
	fun thePausedPictureChangesOnlyWhenTheTargetArrives() =
		playback(shortReadAhead) {
			withHeldTarget { stream ->
				assertEquals(0, frames.last())
				stream.resume()
				expect("paused target") { frames.last() == 8 }
				assertEquals(BackendState.PAUSED, engine.state())
			}
		}

	// seek/play-pending
	@Test
	fun playWaitsForTheOutstandingSeek() =
		playback(shortReadAhead) {
			withHeldTarget { stream ->
				engine.play()
				expect("play requested") { !engine.flag("pause") }
				assertTrue(engine.flag("seeking") || engine.flag("core-idle"))
				assertTrue(frames.none { it > 0 }, frames.distinct().toString())
				stream.resume()
				expect("target playback") { 9 in frames }
				// The held picture, number 0, may be drawn once more while the target loads.
				assertEquals(8, frames.first { it > 0 })
			}
		}

	// line/seek-refresh
	@Test
	fun soundAndPictureResumeTogetherAfterAPartialLoad() =
		playback(shortReadAhead) {
			withHeldTarget { stream ->
				stream.resume()
				engine.play()
				expect("audio at eight") { frames.last() == 8 && audioTime() in 8.0..8.99 }
				expect("audio at nine") { frames.last() == 9 && audioTime() in 9.0..9.99 }
			}
		}

	private suspend fun RestPlayback.withHeldTarget(check: suspend (RestStream) -> Unit) {
		segments()
		RestStream(directory, delayed = TARGET).use { stream ->
			startStream(stream, playing = false)
			assertFalse(TARGET in stream.requests, stream.requests.toString())
			engine.currentTime(8.2)
			expect("target requested") { TARGET in stream.requests }
			check(stream)
		}
	}

	// seek/evicted
	@Test
	fun aLargeBackBufferStillAllowsAPausedSeekOutsideTheCache() =
		playback(shortReadAhead + (RETAIN to "128MiB")) {
			segments()
			RestStream(directory).use { stream ->
				startStream(stream, playing = false)
				assertTrue(engine.buffered() < 8 && TARGET !in stream.requests, stream.requests.toString())
				engine.currentTime(8.2)
				engine.play()
				expect("play after a cache miss") { 9 in frames }
				assertTrue(TARGET in stream.requests && 8 in frames)
			}
		}

	// seek/rapid
	@Test
	fun rapidCacheMissesSettleOnTheLastPicture() =
		playback(shortReadAhead) {
			segments()
			RestStream(directory).use { stream ->
				startStream(stream, playing = false)
				assertTrue(engine.buffered() < 6 && "film6.ts" !in stream.requests, stream.requests.toString())
				listOf(10.2, 6.2, 8.2).forEach(engine::currentTime)
				engine.play()
				expect("last seek") { 9 in frames }
				assertTrue(8 in frames && frames.last() == 9, frames.toString())
			}
		}

	// seek/paused-back
	@Test
	fun resumingInsideRetainedMediaNeedsNoReload() =
		playback(shortReadAhead + (RETAIN to "8MiB")) {
			segments()
			RestStream(directory).use { stream ->
				startStream(stream)
				expect("retained history") { 3 in frames }
				engine.pause()
				val before = stream.requests.toList()
				val count = frames.size
				engine.currentTime(1.2)
				expect("earlier picture") { frames.last() == 1 }
				engine.play()
				expect("playing again") { 2 in frames.drop(count) }
				assertTrue(stream.requests.drop(before.size).none { it in before }, stream.requests.toString())
			}
		}

	// seek/inside-hole
	@Test
	fun seekingIntoAMissingSegmentReachesPlayablePictures() =
		playback(shortReadAhead) {
			segments()
			RestStream(directory, missing = GAP).use { stream ->
				startStream(stream, playing = false)
				assertFalse(GAP in stream.requests, stream.requests.toString())
				engine.currentTime(4.5)
				engine.play()
				expect("beyond the hole") { 6 in frames }
				assertTrue(GAP in stream.requests && 5 in frames && 4 !in frames, stream.requests.toString())
			}
		}

	// line/cross-hole
	@Test
	fun playbackCrossesAMissingSegmentOnItsOwn() =
		playback {
			segments()
			RestStream(directory, missing = GAP).use { stream ->
				startStream(stream)
				engine.playbackRate(2.0)
				expect("continuous playback") { 6 in frames }
				assertTrue(GAP in stream.requests && 3 in frames && 5 in frames, stream.requests.toString())
			}
		}

	// line/retry-segment
	@Test
	fun aTemporarySegmentFailureDoesNotEndPlayback() =
		playback {
			segments()
			RestStream(directory, temporary = GAP).use { stream ->
				startStream(stream)
				engine.playbackRate(2.0)
				expect("after a temporary failure") { 6 in frames }
				assertTrue(GAP in stream.requests && 3 in frames && 5 in frames, stream.requests.toString())
			}
		}

	// start/multiple-segments
	@Test
	fun everySegmentPlaysBeforeTheEnd() =
		playback {
			segments()
			RestStream(directory).use { stream ->
				startStream(stream)
				engine.playbackRate(2.0)
				expect("playlist end") { ended }
				assertEquals((0..LAST_FRAME).toList(), frames.filter { it >= 0 }.distinct())
			}
		}
}
