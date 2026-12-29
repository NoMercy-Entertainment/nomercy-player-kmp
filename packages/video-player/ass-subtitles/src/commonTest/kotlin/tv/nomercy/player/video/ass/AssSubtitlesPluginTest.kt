// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.SubtitleTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AssSubtitlesPluginTest {
	@Test
	fun replacesTheSelectedFileAndClearsOnOff() =
		runTest {
			val requested = mutableListOf<String>()
			val script = "[Script Info]\n[Events]\n"
			val player =
				object : ComposedPlayer(
					backend = null,
					fetcher = { url, _ ->
						requested += url
						FetchResponse(status = 200, body = script + url)
					},
				) {
					var active: SubtitleTrack? = null

					override fun subtitle(): SubtitleTrack? = active

					fun select(url: String?) {
						active =
							url?.let { SubtitleTrack(id = "en", language = "en", label = "English", format = "ass", url = it) }
						emit(CoreEvents.Subtitle, SubtitlePayload(if (active == null) null else 0.0))
					}
				}
			player.setup()
			val native = RecordingRenderer()
			val plugin = AssSubtitlesPlugin(native)
			plugin.dispatcher = StandardTestDispatcher(testScheduler)
			val invalidated = mutableListOf<String?>()
			plugin.onFrameInvalidated = { invalidated += native.content }
			player.addPlugin(plugin)
			player.select("first.ass")
			advanceUntilIdle()
			assertEquals(script + "first.ass", native.content)
			player.select("stale.ass")
			player.select("next.ass")
			advanceUntilIdle()
			assertEquals(listOf("first.ass", "next.ass"), requested)
			assertEquals(script + "next.ass", native.content)
			player.select(null)
			advanceUntilIdle()
			assertEquals("", native.content)
			assertEquals(listOf<String?>(script + "first.ass", script + "next.ass", ""), invalidated)
			plugin.dispose()
			advanceUntilIdle()
			assertTrue(native.released)
		}
}
