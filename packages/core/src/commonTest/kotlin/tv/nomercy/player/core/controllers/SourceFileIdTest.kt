// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.device.Part
import tv.nomercy.player.core.device.Proof
import tv.nomercy.player.core.device.ReasonCode
import tv.nomercy.player.core.device.SourceContainer
import tv.nomercy.player.core.device.SourceEvents
import tv.nomercy.player.core.device.SourceOffer
import tv.nomercy.player.core.device.SourceSwitched
import tv.nomercy.player.core.device.SourceVersion
import tv.nomercy.player.core.device.Verdict
import tv.nomercy.player.core.device.playsWell
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.testing.FakeVideoBackend
import kotlin.test.Test
import kotlin.test.assertEquals

class SourceFileIdTest {
	private data class Film(
		override val offer: SourceOffer,
		override val id: String = "film",
		override val url: String = "",
		override val title: String? = null,
	) : PlaylistItem

	private val engine = FakeVideoBackend()
	private val told = mutableListOf<Pair<String, String?>>()

	private fun version(
		id: String,
		fileId: String?,
	) = SourceVersion(id, "https://example.com/$id.mp4", SourceContainer.MP4, fileId = fileId)

	private suspend fun TestScope.playing(vararg versions: SourceVersion): ComposedPlayer {
		val player = ComposedPlayer(backend = engine, video = engine, scope = backgroundScope)
		player.on(SourceEvents.Chosen) { told += it.id to it.fileId }
		player.on(SourceEvents.Switched) { told += it.to to it.fileId }
		player.setup(PlayerConfig())
		player.load(Film(SourceOffer("offer-1", versions.toList(), emptyList())))
		return player
	}

	@Test
	fun theChosenSourceNamesItsFile() =
		runTest {
			playing(version("v:0", "file-7"))

			assertEquals(listOf<Pair<String, String?>>("v:0" to "file-7"), told)
		}

	@Test
	fun aSourceWithoutAFileNamesNone() =
		runTest {
			playing(version("v:0", null))

			assertEquals(listOf<Pair<String, String?>>("v:0" to null), told)
		}

	@Test
	fun aSwitchTheEngineReportsNamesTheFileOfTheNewSource() =
		runTest {
			val player = playing(version("v:0", "file-7"), version("v:1", "file-8"))
			val judged = mutableListOf<Boolean>()
			player.on(SourceEvents.Switched) { judged += it.verdicts?.containsKey(Part.CONTAINER) == true }
			told.clear()

			val because: Verdict = playsWell(ReasonCode.SYSTEM_SAYS_SMOOTH, Proof.NotKnown)
			engine.fire(CanonicalBackendEvent.SOURCE_SWITCHED, SourceSwitched("v:0", "v:1", because, atSeconds = 12.0))

			assertEquals(listOf<Pair<String, String?>>("v:1" to "file-8"), told)
			assertEquals(listOf(true), judged)
		}
}
