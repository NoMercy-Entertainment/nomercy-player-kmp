// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports.engines

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StartProbeTest {
	private var asked = 0

	@Test
	fun aLibraryThatArrivesLaterIsFound() {
		val probe = StartProbe { if (++asked == 1) "not there yet" else null }

		assertEquals("not there yet", probe.whyNot())
		assertNull(probe.whyNot())
	}

	@Test
	fun aStartIsNotTriedAgain() {
		val probe = StartProbe { null.also { asked++ } }
		repeat(3) { probe.whyNot() }

		assertEquals(1, asked)
	}
}
