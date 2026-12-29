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

private const val NO_WAITING = """event {"name":"waiting"} did not come in order; "waiting" came with []"""

/** Known bugs of the music player. A fixed bug fails the test. */
private val KNOWN_BUGS: Map<String, List<String>> =
	BUGS_OF_EVERY_PLAYER + mapOf(
		// BackendBridge.kt:390 tells only "backend waiting"; the music player sends no waiting event.
		"engine/dry" to listOf(NO_WAITING),
		"engine/wait-ends-when-time-moves" to listOf(NO_WAITING),
		"engine/wait-while-paused" to listOf(NO_WAITING),
		"engine/wait-is-shown" to listOf(NO_WAITING),
	)

private class ScenarioTrack(override val source: JsonObject) : MusicPlaylistItem, ScenarioSource {
	override val id: String = source.text("id").orEmpty()
	override val url: String = source.text("url").orEmpty()
	override val name: String = source.text("title").orEmpty()
	override val title: String = name
}

class MusicScenarioTest {
	@Test
	fun theSharedScenarios() = runTest {
		checkScenarios("music", KNOWN_BUGS) { engine, scope ->
			val player =
				NMMusicPlayer(
					backend = ScriptedAudioBackend(engine),
					scope = scope,
					fetcher = engine.server,
					storage = FakeStorage(),
				)
			ScenarioPlayer(player, ::ScenarioTrack)
		}
	}
}
