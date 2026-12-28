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

/** How large the picture can be, in the pixels the screen really has. */
class PictureBoxTest {
	private val fullHd = VideoSize(1920, 1080)
	private val ultraHd = VideoSize(3840, 2160)

	@Test
	fun aTelevisionThatDrawsItsUiSmallerStillShowsUltraHd() {
		assertEquals(ultraHd, pictureBox(view = fullHd, ui = fullHd, panel = ultraHd))
		assertEquals(VideoSize(1920, 1080), pictureBox(view = VideoSize(960, 540), ui = fullHd, panel = ultraHd))
	}

	@Test
	fun aPhoneWithoutAViewYetCountsAsItsWholeScreen() {
		val phone = VideoSize(1080, 2400)
		assertEquals(phone, pictureBox(view = null, ui = phone, panel = phone))
	}

	@Test
	fun systemBarsMakeAFullViewNoLargerThanThePanel() {
		val turned = VideoSize(2400, 1080)
		assertEquals(turned, pictureBox(view = turned, ui = VideoSize(2300, 1008), panel = turned))
	}
}
