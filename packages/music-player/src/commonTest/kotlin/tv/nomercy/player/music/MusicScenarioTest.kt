// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.music

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import tv.nomercy.player.music.item.MusicPlaylistItem
import tv.nomercy.player.scenarios.BUGS_OF_EVERY_PLAYER
import tv.nomercy.player.scenarios.ScenarioPlayer
import tv.nomercy.player.scenarios.ScenarioSource
import tv.nomercy.player.scenarios.ScriptedAudioBackend
import tv.nomercy.player.scenarios.checkScenarios
import tv.nomercy.player.scenarios.text
import tv.nomercy.player.testing.FakeStorage
import kotlin.test.Test

private class ScenarioTrack(
	override val source: JsonObject,
) : MusicPlaylistItem,
	ScenarioSource {
	override val id: String = source.text("id").orEmpty()
	override val url: String = source.text("url").orEmpty()
	override val name: String = source.text("title").orEmpty()
	override val title: String = name
}

class MusicScenarioTest {
	@Test
	fun theSharedScenarios() =
		runTest {
			checkScenarios("music", BUGS_OF_EVERY_PLAYER) { engine, scope ->
				val player =
					NMMusicPlayer(
						backend = ScriptedAudioBackend(engine),
						scope = scope,
						fetcher = engine.server,
						storage = FakeStorage(),
					)
				ScenarioPlayer(player, ::ScenarioTrack, crossfadeTo = { next -> player.crossfadeTo(next) })
			}
		}
}
