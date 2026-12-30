// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.BackendState
import tv.nomercy.player.core.ports.Clock
import tv.nomercy.player.core.ports.defaultClock
import tv.nomercy.player.testing.FakeMediaBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TimeControllerTest {
	private class TimeRig(
		private val clock: Clock = defaultClock(),
	) {
		val ctx: PlayerContext = newContext()
		val queue: QueueController = QueueController(ctx)
		val transport: TransportController = TransportController(ctx, queue)
		val time: TimeController = TimeController(ctx, queue, transport, clock)
		val backend: FakeMediaBackend get() = ctx.fakeBackend()

		init {
			backend.stateValue = BackendState.PLAYING
			queue.transport = transport
			queue.wireQueue()
		}

		fun ready(): TimeRig = apply { ctx.transitionPhase(PlayerPhase.READY) }
	}

	@Test
	fun waitingForDataStopsTheClockEvenWhenPlayWasRequested() {
		val stopwatch = TestClock()
		val rig = TimeRig(stopwatch).ready()
		rig.ctx.playState = PlayState.PLAYING
		rig.backend.stateValue = BackendState.LOADING
		repeat(15) {
			assertEquals(0.0, rig.time.time())
			stopwatch.advance(100L)
		}
		rig.backend.stateValue = BackendState.PLAYING
		assertEquals(0.0, rig.time.time())
		stopwatch.advance(100L)
		assertEquals(0.1, rig.time.time())
		rig.backend.stateValue = BackendState.LOADING
		assertEquals(0.0, rig.time.time())
	}

	// A real engine keeps its last position after a stop, and may report it once more.
	@Test
	fun stopGoesBackToTheStartWhateverTheEngineStillSays() =
		runTest {
			val rig = TimeRig().ready()
			rig.transport.play()
			rig.backend.currentTimeValue = 12.0
			assertEquals(12.0, rig.time.time())

			rig.transport.stop()
			rig.backend.stateValue = BackendState.IDLE

			assertEquals(0.0, rig.time.time())
			assertEquals(0.0, rig.time.presentedTime())
		}

	@Test
	fun theTimeGetterAsksTheEngineRatherThanTheRememberedCopy() {
		val rig = TimeRig()
		rig.ctx.internalCurrentTime = 12.5

		// An engine reports timeupdate on its own cadence — libVLC a few times
		// a second — so the remembered copy is stale between them, and anything
		// following the playhead per frame drew the same position repeatedly.
		// The engine's own clock is continuous, so it is the one to ask.
		rig.backend.currentTime(30.0)

		assertEquals(30.0, rig.time.time(), "the getter answered from the remembered copy, not the engine")
	}

	@Test
	fun thePlayheadKeepsMovingBetweenTwoIdenticalEngineReports() {
		// libVLC answers get_time from its last input update, a few times a
		// second, so an engine that is playing hands back the same number for
		// hundreds of milliseconds. Anything following the playhead per frame
		// inherits that: the subtitle overlay redraws sixty times a second and
		// was measured advancing four.
		val stopwatch = TestClock()
		val rig = TimeRig(stopwatch).ready()
		rig.ctx.playState = PlayState.PLAYING
		rig.backend.currentTime(30.0)

		val anchored: Double = rig.time.time()
		stopwatch.advance(100L)

		assertTrue(
			rig.time.time() > anchored,
			"the engine reported the same number twice and the playhead stood still",
		)
	}

	@Test
	fun aPausedEngineHoldsThePlayheadWhereItIs() {
		// The carry is elapsed time, and a paused engine reports the same
		// position forever. Carrying that walks the subtitles into a part of
		// the film nobody is watching.
		val stopwatch = TestClock()
		val rig = TimeRig(stopwatch).ready()
		rig.ctx.playState = PlayState.PAUSED
		rig.backend.currentTime(30.0)

		rig.time.time()
		stopwatch.advance(2_000L)

		assertEquals(30.0, rig.time.time(), "a paused playhead moved")
	}

	@Test
	fun anEngineStillOnTheOpeningFrameDoesNotReachTheNextSecond() {
		val stopwatch = TestClock()
		val rig = TimeRig(stopwatch).ready()
		rig.ctx.playState = PlayState.PLAYING
		repeat(5) {
			assertTrue(rig.time.presentedTime() < 1.0)
			stopwatch.advance(500L)
		}
	}

	@Test
	fun theCarryStopsAtTheCadenceTheEngineReportsAt() {
		// An engine that stops speaking entirely — a stall, a lost backend —
		// must not let the playhead run away on its own. The carry is bounded
		// by how far apart its reports actually are.
		val stopwatch = TestClock()
		val rig = TimeRig(stopwatch).ready()
		rig.ctx.playState = PlayState.PLAYING
		rig.backend.currentTime(30.0)

		rig.time.time()
		stopwatch.advance(10_000L)

		assertTrue(rig.time.time() < 31.0, "the playhead ran away from an engine that went quiet")
	}

	@Test
	fun aReportThatLandsBehindTheCarryDoesNotJerkThePlayheadBack() {
		// The carry runs ahead of the engine's last word, so the next report
		// usually lands BEHIND what was already shown. Snapping to it is a
		// sawtooth: the cue flashes and bounces twice a second, which is worse
		// than the stepping it replaced.
		val stopwatch = TestClock()
		val rig = TimeRig(stopwatch).ready()
		rig.ctx.playState = PlayState.PLAYING
		rig.backend.currentTime(30.0)
		rig.time.time()

		stopwatch.advance(400L)
		val carriedTo: Double = rig.time.time()

		// The engine finally speaks, and it is behind where the carry had got to.
		rig.backend.currentTime(30.2)

		assertTrue(
			rig.time.time() >= carriedTo,
			"the playhead jumped back from $carriedTo when the engine reported 30.2",
		)
	}

	@Test
	fun everyStepIsCloseToRealTimeAcrossASecondOfEngineReports() {
		// The measurement that caught the version before this one: the playhead
		// moved on every frame and still flashed, because it crawled a few
		// milliseconds a frame and then jumped three quarters of a second when
		// the engine spoke. Moving is not the property that matters — moving at
		// roughly the rate time moves is.
		val stopwatch = TestClock()
		val rig = TimeRig(stopwatch).ready()
		rig.ctx.playState = PlayState.PLAYING

		var engineTime = 30.0
		rig.backend.currentTime(engineTime)
		var previous: Double = rig.time.time()
		var worst = 0.0

		repeat(FRAMES) { frame ->
			stopwatch.advance(FRAME_MS)
			// The engine speaks every quarter second, which is libVLC's own
			// cadence, and always about a moment that has already passed.
			if (frame % REPORT_EVERY == 0) {
				engineTime += REPORT_EVERY * FRAME_MS / MILLIS
				rig.backend.currentTime(engineTime)
			}
			val now: Double = rig.time.time()
			worst = maxOf(worst, kotlin.math.abs(now - previous - FRAME_MS / MILLIS))
			previous = now
		}

		assertTrue(worst < WORST_STEP_ERROR, "a frame moved the playhead ${worst}s more than the frame lasted")
	}

	@Test
	fun aBackwardsReportIsFollowed() {
		// A position that goes back is a seek, and a monotonic guard that
		// clamped it would leave the playhead in the part of the film the
		// viewer just left.
		val stopwatch = TestClock()
		val rig = TimeRig(stopwatch).ready()
		rig.ctx.playState = PlayState.PLAYING
		rig.backend.currentTime(30.0)
		rig.time.time()

		stopwatch.advance(50L)
		rig.backend.currentTime(5.0)

		assertEquals(5.0, rig.time.time(), "a seek backwards was clamped away")
	}

	@Test
	fun aSeekOfOneSecondIsToldAtOnce() =
		runTest {
			val stopwatch = TestClock()
			val rig = TimeRig(stopwatch).ready()
			rig.ctx.playState = PlayState.PLAYING
			rig.backend.currentTime(12.0)
			rig.time.time()
			stopwatch.advance(100L)

			rig.time.time(13.0)

			assertEquals(13.0, rig.time.time(), "a jump was smoothed like clock noise")
		}

	private companion object {
		const val FRAMES = 60
		const val FRAME_MS = 16L
		const val REPORT_EVERY = 16
		const val MILLIS = 1_000.0

		// A frame may be off by a frame. Anything larger is a visible jump.
		const val WORST_STEP_ERROR = 0.017

		// What an NTP correction on a television is worth: seconds, in either direction.
		const val CLOCK_STEP_BACK_MS = 4_000L
	}

	private class TestClock : Clock {
		private var millis: Long = 0L

		override fun now(): Long = millis

		fun advance(by: Long) {
			millis += by
		}
	}

	// A television syncing its time backwards inverted the slew bounds and coerceIn
	// threw, killing the app mid-playback three times in a day (2026-09-19).
	@Test
	fun aClockThatStepsBackwardsKeepsThePlayerAlive() {
		val stopwatch = TestClock()
		val rig = TimeRig(stopwatch).ready()
		rig.ctx.playState = PlayState.PLAYING
		rig.backend.currentTime(30.0)
		rig.time.time()
		stopwatch.advance(200L)
		val before: Double = rig.time.time()

		stopwatch.advance(-CLOCK_STEP_BACK_MS)

		assertEquals(before, rig.time.time(), "the playhead did not survive a clock that went back")
	}

	@Test
	fun theClockCatchesUpAfterSteppingBackwards() {
		val stopwatch = TestClock()
		val rig = TimeRig(stopwatch).ready()
		rig.ctx.playState = PlayState.PLAYING
		rig.backend.currentTime(30.0)
		rig.time.time()
		stopwatch.advance(-CLOCK_STEP_BACK_MS)
		rig.time.time()

		stopwatch.advance(500L)
		rig.backend.currentTime(30.5)

		assertEquals(30.5, rig.time.time(), "the clock stayed stuck after the time change")
	}

	@Test
	fun progressIsStillWrittenAfterTheClockStepsBackwards() {
		val stopwatch = TestClock()
		val rig = TimeRig(stopwatch).ready()
		rig.ctx.playState = PlayState.PLAYING
		val progress = EventLog().capture(rig.ctx, CoreEvents.Progress)
		rig.ctx.emit(CoreEvents.Time, TimeUpdate(time = 10.0, duration = 100.0, percentage = 10.0))

		stopwatch.advance(-CLOCK_STEP_BACK_MS)
		rig.ctx.emit(CoreEvents.Time, TimeUpdate(time = 11.0, duration = 100.0, percentage = 11.0))

		assertEquals(listOf(10.0, 11.0), progress.map { it.time }, "watch progress stopped until wall time caught up")
	}

	@Test
	fun anUnsafePositionNeverReachesTheEngineOrTheSeekChannel() =
		runTest {
			val rig = TimeRig().ready()
			rig.ctx.internalCurrentTime = 12.0
			rig.ctx.internalDuration = 60.0
			val seeks = EventLog().capture(rig.ctx, CoreEvents.Seek)
			for (seconds in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.MAX_VALUE)) {
				rig.time.time(seconds)
				rig.time.seekByPercentage(seconds)
				rig.time.forward(seconds)
				rig.time.rewind(seconds)
				rig.transport.rewind(seconds)
				rig.transport.forward(seconds)
			}
			rig.ctx.on(CoreEvents.BeforeSeek) { it.data = it.data.copy(time = Double.NaN) }
			rig.transport.restart()

			assertEquals(12.0, rig.ctx.internalCurrentTime)
			assertTrue(rig.backend.seekedTo.isEmpty())
			assertTrue(seeks.isEmpty())
		}

	@Test
	fun anUnknownDurationDoesNotCapASkipAtTheDefaultStep() =
		runTest {
			val rig = TimeRig(TestClock()).ready()
			rig.time.configure(PlayerConfig(seekStep = 15.0))
			rig.time.forward()
			rig.time.rewind()
			rig.time.configure(PlayerConfig())
			rig.time.forward()
			rig.time.changeSeekStep(20.0)
			rig.time.forward()
			rig.time.rewind()
			rig.time.forward(25.0)
			assertEquals(listOf(15.0, 0.0, 10.0, 30.0, 10.0, 35.0), rig.backend.seekedTo)
		}

	@Test
	fun seekingClampsBelowZeroAndAnnouncesSeekThenSeeked() =
		runTest {
			val rig = TimeRig().ready()
			val seeks = EventLog().capture(rig.ctx, CoreEvents.Seek)
			val seekeds = EventLog().capture(rig.ctx, CoreEvents.Seeked)

			rig.time.time(-4.0)

			assertEquals(0.0, rig.ctx.internalCurrentTime)
			assertEquals(0.0, seeks.single().time)
			assertEquals(0.0, seekeds.single().time)
			assertEquals(listOf(0.0), rig.backend.seekedTo)
		}

	@Test
	fun aRefusedSeekLeavesThePlayheadAndTheEngineAlone() =
		runTest {
			val rig = TimeRig().ready()
			rig.ctx.internalCurrentTime = 5.0
			rig.ctx.on(CoreEvents.BeforeSeek) { it.preventDefault() }
			var prevented = 0
			rig.ctx.on(CoreEvents.SeekPrevented) { prevented += 1 }

			rig.time.time(20.0)

			assertEquals(1, prevented)
			assertEquals(5.0, rig.ctx.internalCurrentTime)
			assertTrue(rig.backend.seekedTo.isEmpty())
		}

	@Test
	fun durationComesFromTheContextAndBufferedFromTheEngine() {
		val rig = TimeRig()
		rig.ctx.internalDuration = 120.0
		rig.backend.bufferedValue = 30.0

		assertEquals(120.0, rig.time.duration())
		assertEquals(30.0, rig.time.buffered())
	}

	@Test
	fun percentageIsZeroBeforeADurationIsKnown() {
		val rig = TimeRig()
		rig.ctx.internalCurrentTime = 10.0

		// Not a division by zero, and not NaN reaching a progress bar.
		assertEquals(0.0, rig.time.percentage())

		rig.ctx.internalDuration = 40.0
		assertEquals(25.0, rig.time.percentage())
	}

	@Test
	fun seekingByPercentageLandsOnTheRightSecond() =
		runTest {
			val rig = TimeRig().ready()
			rig.ctx.internalDuration = 200.0

			rig.time.seekByPercentage(25.0)

			assertEquals(50.0, rig.ctx.internalCurrentTime)
		}

	@Test
	fun seekingByPercentageDoesNothingBeforeADurationIsKnown() =
		runTest {
			val rig = TimeRig().ready()
			rig.ctx.internalDuration = 0.0

			rig.time.seekByPercentage(50.0)

			// Would otherwise jump to zero, which is not where the viewer let go.
			assertTrue(rig.backend.seekedTo.isEmpty())
		}

	@Test
	fun theRateIsClampedForwardedAndAnnouncedTwice() =
		runTest {
			val rig = TimeRig()
			var announced = -1.0
			var fromEngine = -1.0
			rig.ctx.on(CoreEvents.PlaybackRate) { announced = it.rate }
			rig.ctx.on(CoreEvents.BackendRateChange) { fromEngine = it.rate }

			rig.time.playbackRate(3.0)

			assertEquals(2.0, rig.ctx.playbackRate)
			assertEquals(2.0, announced)
			assertEquals(2.0, fromEngine)
			assertEquals(listOf(2.0), rig.backend.ratesSet)
		}

	@Test
	fun aRefusedRateChangeLeavesTheRateAlone() =
		runTest {
			val rig = TimeRig()
			rig.ctx.on(CoreEvents.BeforePlaybackRate) { it.preventDefault() }
			var prevented = 0
			rig.ctx.on(CoreEvents.PlaybackRatePrevented) { prevented += 1 }

			rig.time.playbackRate(1.5)

			assertEquals(1, prevented)
			assertEquals(1.0, rig.ctx.playbackRate)
			assertTrue(rig.backend.ratesSet.isEmpty())
		}

	@Test
	fun theOfferedRatesAreOrderedAndIncludeNormalSpeed() {
		val rates = TimeRig().time.playbackRates()

		assertEquals(rates.sorted(), rates)
		assertTrue(rates.contains(1.0))
	}

	@Test
	fun endingSoonFiresOnceNotOnEveryTimeUpdateInsideTheWindow() =
		runTest {
			val rig = TimeRig()
			rig.queue.queue(items("a"))
			rig.queue.item("a")
			var fires = 0
			var remaining = -1.0
			rig.ctx.on(CoreEvents.ItemEndingSoon) {
				fires += 1
				remaining = it.remaining
			}

			rig.time.checkItemEndingSoon(currentTime = 95.0, duration = 100.0)
			rig.time.checkItemEndingSoon(currentTime = 96.0, duration = 100.0)
			rig.time.checkItemEndingSoon(currentTime = 97.0, duration = 100.0)

			// A preloader that restarted on every tick would fetch the next item
			// once per frame.
			assertEquals(1, fires)
			assertEquals(5.0, remaining)
		}

	@Test
	fun endingSoonDoesNotFireOutsideTheWindowOrWithoutADuration() =
		runTest {
			val rig = TimeRig()
			rig.queue.queue(items("a"))
			var fires = 0
			rig.ctx.on(CoreEvents.ItemEndingSoon) { fires += 1 }

			rig.time.checkItemEndingSoon(currentTime = 10.0, duration = 100.0)
			rig.time.checkItemEndingSoon(currentTime = 10.0, duration = 0.0)

			assertEquals(0, fires)
		}

	@Test
	fun theEndingSoonLatchCanBeClearedForARewind() =
		runTest {
			val rig = TimeRig()
			rig.queue.queue(items("a"))
			var fires = 0
			rig.ctx.on(CoreEvents.ItemEndingSoon) { fires += 1 }

			rig.time.checkItemEndingSoon(95.0, 100.0)
			rig.time.resetItemEndingSoonLatch()
			rig.time.checkItemEndingSoon(95.0, 100.0)

			assertEquals(2, fires)
		}

	@Test
	fun theEnginesOwnTickIsWhatFiresEndingSoon() =
		runTest {
			// The check existed, was tested, and nothing in the player called it, so
			// itemEndingSoon never fired outside its own test — and the auto-advance
			// window, the preload head start and an "up next" card all wait on it.
			// Driven through the event the engine's tick actually produces rather
			// than by calling the check, which is what the gap was.
			val rig = TimeRig()
			rig.queue.queue(items("a"))
			var fires = 0
			rig.ctx.on(CoreEvents.ItemEndingSoon) { fires += 1 }

			rig.ctx.emit(CoreEvents.Time, TimeUpdate(time = 95.0, duration = 100.0, percentage = 95.0))

			assertEquals(1, fires)
		}

	@Test
	fun theEndingSoonPayloadCarriesTheItemItIsAbout() =
		runTest {
			val rig = TimeRig()
			rig.queue.queue(items("a", "b"))
			rig.queue.item("b")
			var seenId: String? = null
			rig.ctx.on(CoreEvents.ItemEndingSoon) { seenId = it.item?.id }

			rig.time.checkItemEndingSoon(95.0, 100.0)

			// By the time a preloader finishes, the cursor may have moved on.
			assertEquals("b", seenId)
		}
}
