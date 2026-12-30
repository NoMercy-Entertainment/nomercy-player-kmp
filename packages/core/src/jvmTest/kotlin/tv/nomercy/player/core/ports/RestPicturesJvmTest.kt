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
import kotlin.test.assertTrue

class RestPicturesJvmTest {
	// start/paused-frame
	@Test
	fun preparationShowsTheFirstPictureBeforePlay() =
		playback {
			open(movie())
			assertEquals(BackendState.PAUSED, engine.state())
			assertEquals(0, frames.last())
		}

	// start/offset
	@Test
	fun playbackOpensOnTheRequestedSecond() =
		playback {
			open(movie(), LoadOptions(startPositionMs = 6_000, autoplay = true))
			assertEquals(6, frames.first { it >= 0 })
			expect("advancing from six") { 7 in frames }
		}

	// seek/final-frame
	@Test
	fun scrubbingToTheEndShowsTheLastPicture() =
		playback {
			open(movie())
			engine.currentTime(engine.duration())
			expect("final picture") { frames.last() == LAST_FRAME }
			assertTrue(engine.flag("pause"))
		}

	// seek/transport-stream
	@Test
	fun seekingNearTheTransportStreamEndReachesTheLastPicture() =
		playback {
			open(movie("film.ts"))
			engine.currentTime(engine.duration() - 0.6)
			engine.play()
			expect("transport stream end") { ended }
			assertEquals(LAST_FRAME, frames.last())
		}

	// seek/stale-frame
	@Test
	fun anOpenDecoderDropsOldPicturesAfterTheSeek() =
		playback {
			open(movie())
			engine.play()
			expect("before seek") { 1 in frames }
			val decoder = engine.property("video-codec")
			assertTrue(!decoder.isNullOrEmpty())
			engine.currentTime(8.0)
			expect("new pictures") { 9 in frames }
			assertEquals(decoder, engine.property("video-codec"))
			val after = frames.dropWhile { it != 8 }
			assertTrue(after.isNotEmpty() && after.all { it >= 8 }, frames.toString())
		}

	// line/unequal-end
	@Test
	fun theVideoFinishesAfterTheAudioEnds() =
		playback {
			open(movie(audioSeconds = 3))
			engine.playbackRate(2.0)
			engine.play()
			expect("video end") { ended }
			assertTrue(4 in frames && 8 in frames && frames.last() == LAST_FRAME, frames.toString())
		}

	// line/short-track-return
	@Test
	fun returningFromTheSilentTailRestartsAudio() =
		playback {
			open(movie(audioSeconds = 3))
			engine.play()
			expect("silent tail") { 4 in frames && !engine.flag("eof-reached") }
			engine.currentTime(0.5)
			expect("earlier audio") { audioTime() in 0.5..1.5 }
			expect("audio advances with picture") { audioTime() in 1.6..2.9 && frames.last() in 1..2 }
		}
}

internal fun RestPlayback.audioTime(): Double = engine.property("audio-pts")?.toDoubleOrNull() ?: Double.NaN
