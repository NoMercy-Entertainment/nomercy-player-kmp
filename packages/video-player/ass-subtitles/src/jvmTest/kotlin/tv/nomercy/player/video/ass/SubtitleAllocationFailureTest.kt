// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayerConfig
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SubtitleAllocationFailureTest {
	@Test
	fun aFileTheHeapCannotHoldIsToldAsTooLarge() =
		runTest {
			val player =
				ComposedPlayer(backend = null, fetcher = { _, _ -> throw OutOfMemoryError("Failed to allocate") })
			val plugin =
				AssSubtitlesPlugin(RecordingRenderer()).also { it.dispatcher = StandardTestDispatcher(testScheduler) }
			val codes = mutableListOf<String>()
			val facts = mutableListOf<Map<String, Any?>>()
			player.setup(PlayerConfig())
			player.addPlugin(plugin)
			player.on(CoreEvents.Warning) { event ->
				codes += event.code
				facts += event.context
			}

			plugin.subtitle("https://media.example.test/film/eng.ass?token=secret")
			advanceUntilIdle()

			assertEquals(listOf("video:subtitles/too-large"), codes)
			assertEquals(mapOf<String, Any?>("url" to "https://media.example.test/film/eng.ass"), facts.single())
			plugin.dispose()
			advanceUntilIdle()
		}
}
