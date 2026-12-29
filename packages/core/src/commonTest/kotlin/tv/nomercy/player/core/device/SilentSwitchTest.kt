// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Every change of version that the viewer did not pick is told. */
class SilentSwitchTest {
	private fun switched(isPicked: Boolean): SourceSwitched? {
		val playing = PlayingSources()
		playing.loading("v:0") { null }
		playing.playing("v:0", atSeconds = 0.0, isPicked = false)
		playing.loading("v:1") { null }
		return playing.playing("v:1", atSeconds = 8.0, isPicked = isPicked)
	}

	@Test
	fun aChangeNothingExplainsSaysSo() {
		val told: SourceSwitched? = switched(isPicked = false)

		assertEquals(ReasonCode.UNEXPLAINED_ERROR, told?.because?.reason)
		assertEquals(Proof.Measured(8.0), told?.because?.proof)
	}

	@Test
	fun aVersionTheViewerPickedIsNoChangeOfThePlayer() {
		assertNull(switched(isPicked = true))
	}
}
