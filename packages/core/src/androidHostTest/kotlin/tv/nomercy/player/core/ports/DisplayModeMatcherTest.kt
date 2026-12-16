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
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// The mode list of the Nokia Streaming Box 8010 (dumpsys display): every rate
// sits in its own group and none is seamless, so the only safe key is
// width + height + refresh rate, never the mode id.
class DisplayModeMatcherTest {
	private val rates: List<Float> =
		listOf(59.94006f, 60f, 50f, 29.97003f, 30f, 25f, 23.976025f, 24.000002f)

	private val modes: List<PanelMode> =
		listOf(
			Triple(3840, 2160, 3),
			Triple(1920, 1080, 20),
			Triple(1280, 720, 40),
		).flatMap { (w, h, base) -> rates.mapIndexed { i, r -> PanelMode(w, h, r, base + i) } }

	private val active: PanelMode = PanelMode(3840, 2160, 59.94006f, 3)

	private fun pick(fps: Float): PanelMode? = DisplayModeMatcher.pick(fps, active, modes)

	private fun picked(fps: Float): PanelMode = assertNotNull(pick(fps))

	@Test
	fun a23976EpisodeKeepsTheActiveResolution() {
		val mode = picked(23.976f)
		assertEquals(3840, mode.width)
		assertEquals(2160, mode.height)
		assertEquals(23.976025f, mode.refreshRate)
	}

	@Test
	fun eachBroadcastRateFindsItsOwnMode() {
		assertEquals(24.000002f, picked(24f).refreshRate)
		assertEquals(25f, picked(25f).refreshRate)
		assertEquals(29.97003f, picked(29.97f).refreshRate)
		assertEquals(50f, picked(50f).refreshRate)
		assertEquals(59.94006f, picked(59.94f).refreshRate)
	}

	@Test
	fun anUnknownRateLeavesTheModeAlone() {
		assertNull(pick(17f))
	}

	@Test
	fun aRatelessVideoLeavesTheModeAlone() {
		assertNull(pick(0f))
		assertNull(pick(Float.NaN))
	}

	@Test
	fun anIntegerMultipleIsTheSecondChoice() {
		val onlyDouble: List<PanelMode> =
			listOf(active, PanelMode(3840, 2160, 47.952f, 9), PanelMode(3840, 2160, 71.928f, 10))
		assertEquals(47.952f, assertNotNull(DisplayModeMatcher.pick(23.976f, active, onlyDouble)).refreshRate)
	}

	@Test
	fun aSmallerResolutionIsNeverChosen() {
		val onlyHd: List<PanelMode> = listOf(active, PanelMode(1920, 1080, 23.976025f, 14))
		assertNull(DisplayModeMatcher.pick(23.976f, active, onlyHd))
	}
}
