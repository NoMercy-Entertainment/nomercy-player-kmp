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

class MpvDesktopDecodingTest {
	@Test
	fun theDesktopPlayerAsksMpvForTheGraphicsChip() {
		val mpv = FakeLibMpv()

		MpvVideoBackend(mpv.library).release()

		assertEquals(listOf("auto-copy-safe"), mpv.valuesOf("hwdec"))
	}
}
