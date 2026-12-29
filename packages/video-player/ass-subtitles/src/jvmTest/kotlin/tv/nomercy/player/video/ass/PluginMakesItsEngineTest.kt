// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.ports.PlatformContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** An app names the plugin and nothing of the engine behind it. */
class PluginMakesItsEngineTest {
	@Test
	fun thePluginBringsAnEngineThatTakesAFont() =
		runTest {
			val probe = LibassRequirement.rendererOrSkip()
			if (probe != null) {
				probe.release()
				val plugin = assertNotNull(AssSubtitlesPlugin.create(PlatformContext()), AssSubtitlesPlugin.whyUnavailable())
				plugin.addFontLate("face.ttf", fontWithNames("Family", "Family"))

				assertEquals(listOf("face.ttf"), plugin.loadedFonts)
				plugin.dispose()
			}
		}
}
