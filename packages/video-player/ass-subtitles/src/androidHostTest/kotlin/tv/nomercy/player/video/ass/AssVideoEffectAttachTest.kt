// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AssVideoEffectAttachTest {
	@Test
	fun aTrackChangeInvalidatesTheFramesAndRedrawsOnceAndDetachDropsTheRenderer() {
		val renderer = RecordingRenderer()
		val plugin = AssSubtitlesPlugin(renderer)
		val effect = AssVideoEffect(Long.MAX_VALUE)
		var redraws = 0

		effect.attach(plugin) { redraws++ }
		assertSame(renderer, effect.renderer)

		effect.owner = Any()
		runBlocking { plugin.clear() }
		assertNull(effect.owner)
		assertEquals(1, redraws)

		effect.detach()
		assertNull(effect.renderer)
	}
}
