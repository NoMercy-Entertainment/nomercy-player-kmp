// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.test.runTest
import tv.nomercy.libass.GovernorOptions
import tv.nomercy.libass.LibassEngineOptions
import kotlin.test.Test
import kotlin.test.assertEquals

/** The settings an app gives the plugin reach the engine that uses them. */
class PluginEngineOptionsTest {
	@Test
	fun aFontOverTheAppsOwnLimitIsRefused() =
		runTest {
			val face = fontWithNames("Family", "Family")

			assertEquals(listOf("face.ttf"), fontsAfterAdding(face, face.size))
			assertEquals(emptyList(), fontsAfterAdding(face, face.size - 1))
		}

	private suspend fun fontsAfterAdding(
		face: ByteArray,
		limit: Int,
	): List<String> {
		val options = LibassEngineOptions(GovernorOptions(maxFontBytes = limit))
		val plugin = AssSubtitlesPlugin(RecordingRenderer(), options = options)
		plugin.addFontLate("face.ttf", face)
		return plugin.loadedFonts
	}
}
