// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.media

import tv.nomercy.player.core.cues.Cue
import tv.nomercy.player.core.events.CueEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CueTrackerTest {
	@Test
	fun crossingIncludesTheOriginatingTrackerAndTheSameWindowInSeconds() {
		val line = cue(1.25, 2.5, "words")
		val tracker = CueTracker(listOf(line), CueTrackerOptions(trackerId = "captions"))
		val event = CueEvent(tracker.eventFor(line), line.id, line.payload)
		assertEquals("captions", event.trackerId)
		assertEquals(tracker.trackerId, event.trackerId)
		assertEquals(line.payload, event.cue.payload)
		assertEquals(event.startTime, event.cue.start)
		assertEquals(event.endTime, event.cue.end)
	}

	@Test
	fun tolerancePreparesOnlyTheNextCueAndHistoryKeepsTheNewestEntries() {
		val first = cue(1.0, 2.0, "verse")
		val next = cue(2.0, 3.0, "chorus")
		val cues = listOf(first, next)
		val usual = CueTracker(cues)
		assertEquals(emptyList(), usual.advanceTo(0.9).entered)
		assertEquals(32, CueTrackerOptions().historyMax)
		val options = CueTrackerOptions(tolerance = 0.25, trackerId = "lyrics", historyMax = 1)
		val tracker = CueTracker(cues, options)
		assertEquals(listOf(first), tracker.advanceTo(0.75).entered)
		assertEquals(listOf(next), tracker.advanceTo(1.75).entered)
		assertEquals(listOf(next), tracker.history())
		assertEquals("lyrics", tracker.eventFor(next).trackerId)
		assertEquals("chorus", tracker.eventFor(next).cue.payload)
		tracker.load(emptyList())
		assertEquals(emptyList(), tracker.history())
	}

	private fun cue(
		start: Double,
		end: Double,
		text: String,
	) = Cue(id = text, start = start, end = end, payload = text)

	@Test
	fun aPositionInsideACueEntersIt() {
		val tracker = CueTracker(listOf(cue(0.0, 2.0, "one")))

		val crossing = tracker.advanceTo(1.0)

		assertEquals(listOf("one"), crossing.entered.map { it.payload })
		assertEquals("one", tracker.line?.payload)
	}

	// A tracker that reported the same line on every time update would make a
	// consumer dedupe what it already knows.
	@Test
	fun stayingInsideTheSameCueReportsNothing() {
		val tracker = CueTracker(listOf(cue(0.0, 5.0, "one")))
		tracker.advanceTo(1.0)

		val crossing = tracker.advanceTo(2.0)

		assertTrue(!crossing.changed, "expected no crossing, got $crossing")
		assertEquals("one", tracker.line?.payload)
	}

	// A seek can leave one cue and enter another at the same instant, and two
	// separate queries would let a consumer draw the gap between them.
	@Test
	fun leavingOneAndEnteringAnotherIsOneCrossing() {
		val tracker = CueTracker(listOf(cue(0.0, 2.0, "one"), cue(2.0, 4.0, "two")))
		tracker.advanceTo(1.0)

		val crossing = tracker.advanceTo(3.0)

		assertEquals(listOf("one"), crossing.exited.map { it.payload })
		assertEquals(listOf("two"), crossing.entered.map { it.payload })
	}

	// Closed at both ends is the classic way to get a flicker between lines.
	@Test
	fun aCueEndingWhereTheNextBeginsDoesNotOverlap() {
		val tracker = CueTracker(listOf(cue(0.0, 2.0, "one"), cue(2.0, 4.0, "two")))

		tracker.advanceTo(2.0)

		assertEquals(listOf("two"), tracker.active.map { it.payload })
	}

	@Test
	fun aPositionPastTheEndExitsWhateverWasShowing() {
		val tracker = CueTracker(listOf(cue(0.0, 2.0, "one")))
		tracker.advanceTo(1.0)

		val crossing = tracker.advanceTo(9.0)

		assertEquals(listOf("one"), crossing.exited.map { it.payload })
		assertNull(tracker.line)
	}

	// A parser is not required to emit in order, and a caller that had to sort
	// first would be a caller who forgets to.
	@Test
	fun cuesOutOfOrderStillReadInOrder() {
		val tracker = CueTracker(listOf(cue(4.0, 6.0, "late"), cue(0.0, 2.0, "early")))

		assertEquals(listOf("early", "late"), tracker.cues().map { it.payload })
	}

	// Keeping the old set would leave a line from the previous track marked
	// active and never report it leaving.
	@Test
	fun loadingNewCuesForgetsWhereWeWere() {
		val tracker = CueTracker(listOf(cue(0.0, 5.0, "old")))
		tracker.advanceTo(1.0)

		tracker.load(listOf(cue(0.0, 5.0, "new")))
		val crossing = tracker.advanceTo(1.0)

		assertEquals(listOf("new"), crossing.entered.map { it.payload })
		assertTrue(crossing.exited.isEmpty(), "the old cue is gone, not exited")
	}

	@Test
	fun overlappingCuesAreBothActive() {
		val tracker = CueTracker(listOf(cue(0.0, 4.0, "under"), cue(1.0, 2.0, "over")))

		tracker.advanceTo(1.5)

		assertEquals(listOf("under", "over"), tracker.active.map { it.payload })
	}
}
