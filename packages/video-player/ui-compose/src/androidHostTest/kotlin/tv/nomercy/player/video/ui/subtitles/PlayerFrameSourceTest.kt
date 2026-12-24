// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.subtitles

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Presentation times in seconds, as the decoder announces them, and in milliseconds.
private const val PTS_1 = 1.0
private const val PTS_2 = 1.042
private const val PTS_3 = 1.083
private const val PTS_4 = 1.125
private const val MS_1 = 1000L
private const val MS_2 = 1042L
private const val MS_3 = 1083L
private const val MS_4 = 1125L
private const val SEEK_PTS = 8.03
private const val SEEK_MS = 8030L
private const val RESTART_PTS = 1.001
private const val RESTART_MS = 1001L
private const val TV_RATE = 59.94f
private const val EUROPEAN_RATE = 50f
private const val FAST_RATE = 120f
private const val ONE_SECOND_NS = 1000 * NANOS_PER_MILLI
private const val FIRST_BOUNDARY_MS = 10L
private const val LAST_BOUNDARY_MS = 600_000L
private const val MICROS_PER_MILLI = 1000
private const val MICROS_PER_SECOND = 1_000_000.0
private const val MILLIS_PER_SECOND = 1000.0

private fun at(millis: Long): Long = millis * NANOS_PER_MILLI

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerFrameSourceTest {
	@Test
	fun aBacklogUsesTheSameDeadlineAsTheDisplayGate() =
		runTest {
			val now = ONE_SECOND_NS
			val frames = DecoderFrames { now }
			frames.announce(PTS_1, now - at(millis = 20))
			frames.announce(PTS_2, now + at(millis = 22))
			frames.announce(PTS_3, now + ONE_SECOND_NS)

			// The middle frame already needs to be handed to Compose. The last is still early.
			assertEquals(MS_2, frames.next().timeMs)
			assertEquals(MS_3, frames.next().timeMs)
		}

	@Test
	fun aSlowSignCanBeReplacedAtTheCutButNeverByAnEarlyFrame() =
		runTest {
			var now = 0L
			val frames = DecoderFrames { now }
			frames.announce(PTS_1, at(millis = 42))
			frames.announce(PTS_2, at(millis = 84))
			assertEquals(MS_1, frames.next().timeMs)
			frames.announce(PTS_3, at(millis = 126))
			frames.announce(PTS_4, at(millis = 168))
			now = at(millis = 126) - DISPLAY_LEAD_NS
			assertEquals(MS_3, frames.pollDue()?.timeMs)
			assertEquals(null, frames.pollDue())
			now = at(millis = 168) - DISPLAY_LEAD_NS - 1
			assertEquals(null, frames.pollDue())
			now++
			assertEquals(MS_4, frames.pollDue()?.timeMs)
			frames.retire()
			assertTrue(runCatching { frames.pollDue() }.exceptionOrNull() is CancellationException)
		}

	@Test
	fun aTvUsesTheSameLeadToCatchUpAndToReleaseWithoutChangingPts() =
		runTest {
			assertEquals(DISPLAY_LEAD_NS, displayLeadNs(null))
			assertEquals(DISPLAY_LEAD_NS, displayLeadNs(EUROPEAN_RATE))
			assertEquals(DISPLAY_LEAD_NS, displayLeadNs(FAST_RATE))
			val lead = displayLeadNs(TV_RATE)
			assertEquals(at(millis = 31), lead)
			val frames = DecoderFrames(lead) { testScheduler.currentTime * NANOS_PER_MILLI }
			frames.announce(PTS_1, at(millis = 100))
			frames.announce(PTS_2, at(millis = 142))
			val first = frames.next()
			frames.awaitRelease(first)
			val releasedMs = at(millis = 69) / NANOS_PER_MILLI
			assertEquals(releasedMs, testScheduler.currentTime)
			assertEquals(MS_1, first.timeMs)
			assertEquals(null, frames.pollDue())
			testScheduler.advanceTimeBy(delayTimeMillis = 42)
			assertEquals(MS_2, frames.pollDue()?.timeMs)
		}

	@Test
	fun aSlowRenderPublishesOnceThenSkipsToTheLatestDueFrame() =
		runTest {
			var now = 0L
			val frames = DecoderFrames(displayLeadNs(TV_RATE)) { now }
			frames.announce(PTS_1, at(millis = 40))
			val first = frames.next()

			// Each picture costs more than one 23.976 fps frame on the affected TV.
			now = at(millis = 88)
			frames.announce(PTS_2, at(millis = 82))
			frames.announce(PTS_3, at(millis = 124))
			frames.awaitRelease(first)
			assertEquals(null, frames.pollDue())
			// Nothing was consumed while deciding to publish. The next selection
			// coalesces the backlog and leaves the first future frame untouched.
			now = at(millis = 130)
			frames.announce(PTS_4, at(millis = 166))
			assertEquals(MS_3, frames.next().timeMs)
			assertEquals(MS_4, frames.next().timeMs)
		}

	@Test
	fun aSlowReplacementCannotTriggerAThirdRenderBeforePaint() =
		runTest {
			var now = 0L
			val frames = DecoderFrames(at(millis = 31)) { now }
			frames.announce(PTS_1, at(millis = 1))
			val first = frames.next()
			now = at(millis = 16)
			frames.announce(PTS_2, at(millis = 43))
			frames.awaitRelease(first)
			val replacement = checkNotNull(frames.pollDue())
			assertEquals(MS_2, replacement.timeMs)
			now = at(millis = 60)
			frames.announce(PTS_3, at(millis = 85))
			frames.awaitRelease(replacement)
			assertEquals(null, frames.pollDue())
			assertEquals(MS_3, frames.next().timeMs)
		}

	@Test
	fun waitingForTheDecoderDoesNotUseTheRenderBudget() =
		runTest {
			val frames = DecoderFrames(at(millis = 31)) { testScheduler.currentTime * NANOS_PER_MILLI }
			frames.announce(PTS_1, at(millis = 300))
			val first = frames.next()
			testScheduler.advanceTimeBy(delayTimeMillis = 3)
			frames.awaitRelease(first)
			frames.announce(PTS_2, at(millis = 300))
			assertEquals(MS_2, frames.pollDue()?.timeMs)
		}

	@Test
	fun decoderPrecisionPreservesBothSidesOfEveryCueBoundary() {
		for (ms in FIRST_BOUNDARY_MS..LAST_BOUNDARY_MS step FIRST_BOUNDARY_MS) {
			assertEquals(ms, subtitleTimeMillis(ms / MILLIS_PER_SECOND))
			assertEquals(ms - 1, subtitleTimeMillis((ms * MICROS_PER_MILLI - 1) / MICROS_PER_SECOND))
		}
	}

	@Test
	fun aSeekDropsBothThePendingAndQueuedFrames() =
		runTest {
			val old = DecoderFrames()
			val future = System.nanoTime() + ONE_SECOND_NS
			repeat(times = 3) { old.announce(SEEK_PTS + it, future + it) }
			assertEquals(SEEK_MS, old.next().timeMs)
			old.retire()
			assertTrue(runCatching { old.next() }.exceptionOrNull() is CancellationException)
			val current = DecoderFrames()
			current.announce(RESTART_PTS, 0)
			assertEquals(RESTART_MS, current.next().timeMs)
		}

	@Test
	fun aSeekDuringReleaseCannotPublishAnOldBitmap() =
		runTest {
			val old = DecoderFrames()
			old.announce(SEEK_PTS, System.nanoTime() + ONE_SECOND_NS)
			val tick = old.next()
			val release = async { old.awaitRelease(tick) }
			runCurrent()
			assertTrue(release.isActive)
			old.retire()
			release.join()
			assertTrue(release.isCancelled)
		}

	@Test
	fun anItemChangeUnblocksAWaitingConsumer() =
		runTest {
			val old = DecoderFrames()
			val waiting = async { old.next() }
			runCurrent()
			old.retire()
			waiting.join()
			assertTrue(waiting.isCancelled)
		}
}
