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
import tv.nomercy.player.scenarios.ScenarioPlayer
import tv.nomercy.player.scenarios.ScriptedAudioBackend
import tv.nomercy.player.scenarios.checkScenarios
import tv.nomercy.player.scenarios.scenarioServer
import tv.nomercy.player.scenarios.text
import tv.nomercy.player.testing.FakeStorage
import kotlin.test.Test

/** Known bugs: what goes wrong today against the right promise. A fixed bug fails the test. */
private val KNOWN_BUGS: Map<String, List<String>> =
	mapOf(
		// NMMusicPlayer forwards no waiting event; the contract records it as missing.
		"engine/dry" to
			listOf("""event {"name":"waiting"} did not come in order; "waiting" came with []"""),
		// BackendBridge.kt:595, an engine with no frame signal says playing before firstFrame.
		"lifecycle/play-reaches-media-ready" to
			listOf("""event {"name":"playing"} did not come in order; "playing" came with [kotlin.Unit]"""),
	)

private class ScenarioTrack(source: JsonObject) : MusicPlaylistItem {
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
					fetcher = scenarioServer,
					storage = FakeStorage(),
				)
			ScenarioPlayer(player, ::ScenarioTrack)
		}
	}
}
