// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// LineTrackSelectionTest measures bytes per transfer. mpv exposes bytes per second and cache end time.
class MpvLineProfileTest {
	private val readings =
		ConcurrentHashMap(
			mapOf(
				"pause" to "yes",
				"edition-list/count" to "3",
				"edition-list/0/title" to "Bitrate: 580 kbps (h264 [Main] 640x360 30 fps)",
				"edition-list/1/title" to "Bitrate: 1200 kbps (h264 [Main] 960x540 30 fps)",
				"edition-list/2/title" to "Bitrate: 2390 kbps (h264 [Main] 1280x720 30 fps)",
				"current-edition" to "0",
			),
		)
	private val mpv = FakeLibMpv(readings)
	private val heights = mutableListOf(360)

	private fun play(profile: MpvVideoBackend.() -> Unit) {
		val engine = MpvVideoBackend(mpv.library, witness = null)
		try {
			engine.profile()
		} finally {
			engine.release()
		}
	}

	private fun MpvVideoBackend.sample(
		bytesPerSecond: Int,
		pieces: Int,
		seconds: Int = 3,
	) {
		readings["cache-speed"] = bytesPerSecond.toString()
		readings["demuxer-cache-time"] = (pieces * PIECE_SECONDS).toString()
		repeat(seconds * POLLS_PER_SECOND) {
			ladder.tick()
			mpv.valuesOf("edition").lastOrNull()?.let { readings["current-edition"] = it }
			heights += requireNotNull(quality()).height
		}
	}

	@Test
	fun threeFastPiecesReach720p() =
		play {
			for (pieces in 1..3) sample(FAST, pieces)
			assertEquals(720, heights.last())
		}

	@Test
	fun aSlowLineStaysOn360p() =
		play {
			repeat(3) { sample(SLOW, it + 1) }
			assertEquals(setOf(360), heights.toSet())
		}

	@Test
	fun aDropHalfwaySelects360pOnTheNextSample() =
		play {
			for (pieces in 1..3) sample(FAST, pieces)
			repeat(3) { sample(DROP, 1) }
			val halfway = heights.size / 2
			assertEquals(720, heights[halfway])
			assertTrue(heights.drop(halfway + 1).all { it == 360 }, heights.toString())
		}

	@Test
	fun theWaveringProfileStaysWithinFourSwitches() =
		play {
			repeat(12) {
				for (bytesPerSecond in listOf(125_000, 195_000)) {
					repeat(2) { sample(bytesPerSecond, 2, seconds = 2) }
				}
			}
			assertTrue(heights.all { it in 360..540 }, heights.toString())
			val switches = mpv.valuesOf("edition").size
			assertTrue(switches <= 4, "$switches switches")
		}

	private companion object {
		const val POLLS_PER_SECOND = 4
		const val PIECE_SECONDS = 3.2
		const val FAST = 3_280_000 / 8
		const val SLOW = 900_000 / 8
		const val DROP = 250_000 / 8
	}
}
