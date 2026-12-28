// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.preferences

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.VideoItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// An engine says which track is on only after it switched, long after the call that asked.
class OwnSubtitlePickIsNotSavedTest {
	private class Rig(
		val player: NMVideoPlayer,
		val backend: FakeVideoBackend,
		val plugin: VideoPreferencesPlugin,
	)

	private val dutch = SubtitleTrack(id = "s-nld", language = "nld", label = "Full")

	private suspend fun TestScope.rig(config: PlayerConfig): Rig {
		val backend = FakeVideoBackend()
		backend.subtitleTracks = listOf(dutch)
		val player = NMVideoPlayer(backend, backend, backgroundScope, storage = InMemoryStorage())
		player.setup(config)
		player.queue(listOf(VideoItem(id = "a", url = "https://example.com/a.m3u8", title = "A")))
		val plugin = VideoPreferencesPlugin(player)
		player.addPlugin(plugin)
		return Rig(player, backend, plugin)
	}

	private suspend fun TestScope.confirm(rig: Rig) {
		// The name is internal to core; this is the engine's own word for it.
		rig.backend.fire("subtitleselectionapplied", null)
		runCurrent()
		rig.plugin.awaitWrites()
	}

	@Test
	fun theDefaultTrackTheEngineConfirmsLaterIsNotAPickOfTheViewer() =
		runTest {
			val rig: Rig = rig(PlayerConfig(defaultSubtitleLanguage = "nld"))
			rig.player.emit(CoreEvents.MediaReady, Unit)
			runCurrent()

			confirm(rig)

			assertEquals("s-nld", rig.player.subtitle()?.id)
			assertNull(rig.plugin.savedSubtitle())
		}

	@Test
	fun aTrackTheEngineTurnedOnByItselfIsNotSaved() =
		runTest {
			val rig: Rig = rig(PlayerConfig())
			rig.backend.chosenSubtitle = dutch

			confirm(rig)

			assertNull(rig.plugin.savedSubtitle())
		}

	@Test
	fun theTrackTheViewerPickedIsStillSaved() =
		runTest {
			val rig: Rig = rig(PlayerConfig())

			rig.player.subtitle(dutch)
			confirm(rig)

			assertEquals("nld", rig.plugin.savedSubtitle()?.language)
		}
}
