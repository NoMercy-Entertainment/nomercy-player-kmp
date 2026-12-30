// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.ports

import tv.nomercy.player.core.dsp.EqPresets
import tv.nomercy.player.core.plugins.audio.FakeDspGraph
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QueueFadesAndroidHostTest {
	// sound-queue/fade-loses-effects-and-tap
	@Test
	fun theIncomingTrackKeepsTheCurveAndTakesOverTheVisualizer() {
		val outgoing = FakeDspGraph()
		val incoming = FakeDspGraph()
		var audible = outgoing
		val graph = FannedGraph(targets = { listOf(audible) }, audible = { audible })
		val curve = EqPresets.ROCK.bands
		graph.setEqBands(curve)
		graph.bandGain(70, 4.0)
		graph.installFrameTap {}
		assertTrue(outgoing.hasTap())

		graph.adopt(incoming)
		audible = incoming
		graph.audibleChanged()

		assertEquals(curve, incoming.installedBands)
		assertEquals(listOf(70 to 4.0), incoming.bandUpdates)
		assertFalse(outgoing.hasTap())
		assertTrue(incoming.hasTap())
	}
}
