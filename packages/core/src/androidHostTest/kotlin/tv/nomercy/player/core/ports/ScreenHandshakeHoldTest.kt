// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenHandshakeHoldTest {
	private class Screen : RateScreen {
		private val sixty = PanelMode(3840, 2160, 59.94006f, 3)
		private val film = PanelMode(3840, 2160, 23.976025f, 8)

		var active: PanelMode = sixty
		var blanks = true

		fun switchToFilm() {
			active = film
		}

		override fun modes(): List<PanelMode> = listOf(sixty, film)

		override fun activeMode(): PanelMode = active

		override fun blanksOnSwitch(): Boolean = blanks
	}

	private class Target : FrameRateTarget {
		val rates: MutableList<Float> = mutableListOf()

		override fun setFrameRate(
			fps: Float,
			compatibility: Int,
			strategy: Int,
		) {
			rates += fps
		}

		override fun setPreferredMode(modeId: Int) = Unit
	}

	private val context: Context = ApplicationProvider.getApplicationContext()
	private val screen = Screen()
	private val target = Target()

	private fun idle() = shadowOf(Looper.getMainLooper()).idle()

	private fun TestScope.holdAndHandshake(): Pair<ScreenHold, DisplayHandshake> {
		val hold = ScreenHold(backgroundScope, asked = { true }, ask = {}, waiting = {})
		val handshake =
			DisplayHandshake(context, isTv = true, targetFor = { _, _ -> target }, screen = screen, hold = hold) {}
		handshake.attach(Surface(SurfaceTexture(0)), null)
		return hold to handshake
	}

	@Test
	fun aRateTheScreenMustChangeForHoldsUntilItReportsTheNewMode() =
		runTest {
			val (hold, handshake) = holdAndHandshake()

			handshake.onTrackFrameRate(23.976f)
			assertTrue(hold.isHolding)

			handshake.onDisplayReport()
			assertTrue(hold.isHolding, "a report with the old mode is not the change")

			screen.switchToFilm()
			handshake.onDisplayReport()

			assertFalse(hold.isHolding)
		}

	@Test
	fun aRateTheScreenAlreadyShowsNeverHolds() =
		runTest {
			val (hold, handshake) = holdAndHandshake()
			screen.switchToFilm()

			handshake.onTrackFrameRate(23.976f)

			assertFalse(hold.isHolding)
		}

	@Test
	fun aSystemThatKeepsItsRateNeverHolds() =
		runTest {
			val (hold, handshake) = holdAndHandshake()
			screen.blanks = false

			handshake.onTrackFrameRate(23.976f)

			assertFalse(hold.isHolding)
		}

	@Test
	fun turningMatchingOffEndsTheHoldAndAsksNoMore() =
		runTest {
			val (hold, handshake) = holdAndHandshake()
			handshake.onTrackFrameRate(23.976f)

			handshake.enabled = false
			idle()
			handshake.newItem()
			handshake.onTrackFrameRate(23.976f)

			assertFalse(hold.isHolding)
		}

	@Test
	fun aStopFollowedByTheNextItemKeepsTheRate() =
		runTest {
			val (_, handshake) = holdAndHandshake()
			handshake.onTrackFrameRate(23.976f)

			handshake.clearSoon()
			handshake.newItem()
			shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))
			handshake.onTrackFrameRate(23.976f)

			assertEquals(listOf(23.976f), target.rates)
		}

	@Test
	fun aStopWithNothingAfterItFreesTheScreen() =
		runTest {
			val (_, handshake) = holdAndHandshake()
			handshake.onTrackFrameRate(23.976f)

			handshake.clearSoon()
			shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(5))

			assertEquals(listOf(23.976f, 0f), target.rates)
		}
}
