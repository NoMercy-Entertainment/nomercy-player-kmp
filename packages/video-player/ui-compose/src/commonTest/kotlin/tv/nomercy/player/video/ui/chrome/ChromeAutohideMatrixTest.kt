// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import tv.nomercy.player.video.tv.Cancellable
import tv.nomercy.player.video.tv.Scheduler
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Every hold on the autohide, in every order it can pass. Each test ends with only the
// clock moving: a check that was canceled and never armed again shows up no other way.
class ChromeAutohideMatrixTest {
	// A clock with absolute due times: a check that re-arms itself fires again
	// on later time, and a check nobody re-armed never fires again.
	private class ManualScheduler : Scheduler {
		private class Entry(
			val dueAt: Long,
			val action: () -> Unit,
		)

		private val pending: MutableList<Entry> = mutableListOf()
		private var now = 0L

		override fun schedule(
			delayMs: Long,
			action: () -> Unit,
		): Cancellable {
			val entry = Entry(now + delayMs, action)
			pending += entry
			return Cancellable { pending.remove(entry) }
		}

		fun elapse(ms: Long) {
			val target: Long = now + ms
			while (true) {
				val next: Entry = pending.filter { it.dueAt <= target }.minByOrNull { it.dueAt } ?: break
				pending.remove(next)
				now = maxOf(now, next.dueAt)
				next.action()
			}
			now = target
		}

		val outstanding: Int get() = pending.size
	}

	private val scheduler = ManualScheduler()
	private var playing = true

	private fun controller(): ChromeController = ChromeController({ playing }, scheduler, INTERVAL)

	// Three intervals go by with something holding the chrome. Each check that
	// fires finds the hold and must leave exactly one new check behind.
	private fun elapseWhileHeld() {
		scheduler.elapse(INTERVAL * 3)
		assertEquals(1, scheduler.outstanding, "a held chrome was left with no pending check")
	}

	@Test
	fun autohide01_theEngineAnswersNotPlayingAtCheckTimeThenPlayingAgainAndTheChromeStillHides() {
		val chrome = controller()
		chrome.bumpActivity()
		playing = false
		scheduler.elapse(INTERVAL)
		assertTrue(chrome.ui.value.active, "hid while the engine said not playing")

		playing = true
		scheduler.elapse(INTERVAL)

		assertFalse(chrome.ui.value.active, "the autohide never came back after the flicker")
	}

	@Test
	fun autohide02_aMenuThatClosesWhilePlayingLetsTheChromeHide() {
		val chrome = controller()
		chrome.bumpActivity()
		chrome.setMenuOpen(true)
		elapseWhileHeld()

		chrome.setMenuOpen(false)
		scheduler.elapse(INTERVAL)

		assertFalse(chrome.ui.value.active)
	}

	@Test
	fun autohide03_aScrubThatEndsLetsTheChromeHide() {
		val chrome = controller()
		chrome.bumpActivity()
		chrome.setScrubbing(true)
		elapseWhileHeld()

		chrome.setScrubbing(false)
		scheduler.elapse(INTERVAL)

		assertFalse(chrome.ui.value.active)
	}

	@Test
	fun autohide04_aPointerThatLeavesTheControlsLetsTheChromeHide() {
		val chrome = controller()
		chrome.bumpActivity()
		chrome.setControlsHovered(true)
		elapseWhileHeld()

		chrome.setControlsHovered(false)
		scheduler.elapse(INTERVAL)

		assertFalse(chrome.ui.value.active)
	}

	@Test
	fun autohide05_anExternalHoldThatIsReleasedLetsTheChromeHide() {
		val chrome = controller()
		chrome.holdChrome()
		elapseWhileHeld()
		assertTrue(chrome.ui.value.active)

		chrome.releaseChrome()
		scheduler.elapse(INTERVAL)

		assertFalse(chrome.ui.value.active)
	}

	@Test
	fun autohide06_aPausedFilmThatResumesLetsTheChromeHideWithoutAnotherCall() {
		val chrome = controller()
		playing = false
		chrome.bumpActivity()
		elapseWhileHeld()
		assertTrue(chrome.ui.value.active)

		playing = true
		scheduler.elapse(INTERVAL)

		assertFalse(chrome.ui.value.active, "a resumed film kept its controls forever")
	}

	@Test
	fun autohide07_twoHoldsOfDifferentKindsNeedBothToPass() {
		val chrome = controller()
		chrome.bumpActivity()
		chrome.setMenuOpen(true)
		chrome.setScrubbing(true)

		chrome.setMenuOpen(false)
		elapseWhileHeld()
		assertTrue(chrome.ui.value.active, "the scrub was still holding")

		chrome.setScrubbing(false)
		scheduler.elapse(INTERVAL)
		assertFalse(chrome.ui.value.active)
	}

	@Test
	fun autohide08_aHeldChromeAlwaysHasExactlyOnePendingCheckHoweverOftenItIsBumped() {
		val chrome = controller()
		chrome.setMenuOpen(true)

		repeat(5) { chrome.bumpActivity() }
		scheduler.elapse(INTERVAL)

		assertEquals(1, scheduler.outstanding)
	}

	@Test
	fun autohide09_aFlickerAtCheckTimeLeavesACheckPending() {
		val chrome = controller()
		chrome.bumpActivity()
		playing = false

		scheduler.elapse(INTERVAL)

		assertEquals(1, scheduler.outstanding, "the check canceled itself and nothing re-armed")
	}

	@Test
	fun autohide10_thePointerLeavingWhileTheFilmFlickersDoesNotHideThenTheCheckStillWorks() {
		val chrome = controller()
		chrome.bumpActivity()
		playing = false
		chrome.onPointerExit()
		assertTrue(chrome.ui.value.active)
		elapseWhileHeld()

		playing = true
		scheduler.elapse(INTERVAL)

		assertFalse(chrome.ui.value.active)
	}

	@Test
	fun autohide11_aSingleReleaseOfADoubleHoldKeepsTheChromeUpThenTheSecondReleaseHidesIt() {
		val chrome = controller()
		chrome.holdChrome()
		chrome.holdChrome()

		chrome.releaseChrome()
		elapseWhileHeld()
		assertTrue(chrome.ui.value.active)

		chrome.releaseChrome()
		scheduler.elapse(INTERVAL)
		assertFalse(chrome.ui.value.active)
	}

	@Test
	fun autohide12_pausingThenResumingThroughSetPlayingRestartsTheClock() {
		val chrome = controller()
		chrome.bumpActivity()
		playing = false
		chrome.setPlaying(false)
		elapseWhileHeld()

		playing = true
		chrome.setPlaying(true)
		scheduler.elapse(INTERVAL)

		assertFalse(chrome.ui.value.active)
	}

	private companion object {
		const val INTERVAL = 4_000L
	}
}
