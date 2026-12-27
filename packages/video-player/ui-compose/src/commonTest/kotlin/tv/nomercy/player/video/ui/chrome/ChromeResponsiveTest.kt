// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// The web's rule: the band's rank cut first, then what still fits.
class ChromeResponsiveTest {
	// Most cases ask for every control, so a switched-off one cannot make them
	// pass for the wrong reason.
	private val all: (ChromeControl) -> Boolean = { true }

	// The bands are still right — the web picks them with `width <= maxWidth`,
	// and the browser confirmed the boundary sits exactly there.
	@Test
	fun bandsAreChosenByTheirCeiling() {
		assertEquals("xs", breakpointFor(320).name)
		assertEquals("sm", breakpointFor(321).name)
		assertEquals("sm", breakpointFor(480).name)
		assertEquals("md", breakpointFor(481).name)
		assertEquals("md", breakpointFor(720).name)
		assertEquals("lg", breakpointFor(721).name)
		assertEquals("lg", breakpointFor(1024).name)
		assertEquals("xl", breakpointFor(1025).name)
	}

	@Test
	fun theBandsRankCutDecidesVisibility() {
		assertEquals(8, breakpointFor(720).hideAfterRank)
		assertEquals(CHROME_PRIORITY.take(9) - ChromeControl.VOLUME, visibleControls(720, enabled = all))
	}

	@Test
	fun aBandStillDropsWhatDoesNotFit() {
		val narrow = visibleControls(481, enabled = all)
		val wide = visibleControls(600, enabled = all)

		assertEquals("md", breakpointFor(481).name)
		assertEquals("md", breakpointFor(600).name)
		assertTrue(wide.size > narrow.size, "same band, the fit dropped nothing: $narrow vs $wide")
	}

	// Most essential first: whatever else goes, play survives.
	@Test
	fun playSurvivesTheNarrowestBar() {
		assertTrue(ChromeControl.PLAY in visibleControls(320, enabled = all))
	}

	@Test
	fun nothingFitsAtZeroWidth() {
		assertTrue(visibleControls(0, enabled = all).isEmpty())
	}

	// The reserve is real width, not a fudge factor. A bar exactly as wide as
	// the reserve has nothing left for a button.
	@Test
	fun theReservedRowSpaceComesOffTheTop() {
		assertTrue(visibleControls(CHROME_RESERVED_WIDTH, enabled = all).isEmpty())
		assertEquals(
			listOf(ChromeControl.PLAY),
			visibleControls(CHROME_RESERVED_WIDTH + CHROME_BUTTON_WIDTH, enabled = all),
		)
	}

	// Mute costs the slider's width wherever there is a pointer, because the
	// slider expands beside it and the room has to exist before it does.
	@Test
	fun muteIsWiderWhereThereIsAPointer() {
		assertEquals(
			CHROME_BUTTON_WIDTH + CHROME_VOLUME_SLIDER_WIDTH,
			controlFootprint(ChromeControl.MUTE, noHover = false),
		)
		assertEquals(CHROME_BUTTON_WIDTH, controlFootprint(ChromeControl.MUTE, noHover = true))
		assertEquals(CHROME_BUTTON_WIDTH, controlFootprint(ChromeControl.PLAY, noHover = false))
	}

	// ...so a touch bar fits more controls than a pointer bar of the same width.
	@Test
	fun aTouchBarFitsMoreThanAPointerBarOfTheSameWidth() {
		assertTrue(visibleControls(481, noHover = true, enabled = all).size > visibleControls(481, enabled = all).size)
	}

	@Test
	fun portraitDropsItsFixedSet() {
		val portrait = visibleControls(1440, portrait = true, enabled = all)

		CHROME_PORTRAIT_HIDDEN.forEach { control ->
			assertFalse(control in portrait, "$control should be hidden in portrait")
		}
	}

	// A control the item cannot offer is skipped before the fit and charged
	// nothing, so hiding it lets a later control onto the bar rather than
	// leaving a gap.
	@Test
	fun aContentHiddenControlFreesItsSpace() {
		val width = 481
		val full = visibleControls(width, enabled = all)
		val gated = visibleControls(width, contentHidden = { it == ChromeControl.MUTE }, enabled = all)

		assertFalse(ChromeControl.MUTE in gated)
		assertTrue(
			gated.size > full.size - 1,
			"hiding mute left a hole instead of freeing 136dp: $full vs $gated",
		)
	}

	// The walk does not stop at the first control that does not fit. Mute is
	// 136dp wide and everything after it is 40dp, so a bar too narrow for mute
	// still has room for what follows.
	@Test
	fun aControlThatDoesNotFitDoesNotBlockNarrowerOnesBelowIt() {
		val visible = visibleControls(CHROME_RESERVED_WIDTH + 173, enabled = all)

		assertFalse(ChromeControl.MUTE in visible)
		assertTrue(visible.size > 1, "the walk stopped at the first miss: $visible")
	}

	// The volume level is drawn inside mute, so it is never a control of its own.
	@Test
	fun theDefaultSetIsTheWebsRatherThanEverythingRanked() {
		assertEquals(CHROME_DEFAULT_ON - ChromeControl.VOLUME, visibleControls(4000).toSet())
	}

	@Test
	fun everythingIsOnTheBarWhenThereIsRoom() {
		assertEquals(CHROME_PRIORITY - ChromeControl.VOLUME, visibleControls(4000, enabled = all))
	}
}
