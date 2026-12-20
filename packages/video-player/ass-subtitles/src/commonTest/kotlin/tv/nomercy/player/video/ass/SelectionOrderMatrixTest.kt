// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.events.SubtitlesPayload
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.subtitles.AssFrame
import tv.nomercy.player.video.subtitles.AssRenderer
import tv.nomercy.player.video.subtitles.AssSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Every order in which a selection can meet a teardown that is already inside libass.
 *
 * a2720522 fixed one order (off, then on again during the teardown) and its test
 * pins that one. The bug is the finish order of two coroutines, so the cells
 * here vary what the newer selection is: a different track, the same track,
 * off again, and no overlap at all. The last decision must stand in each.
 */
class SelectionOrderMatrixTest {
	// TEARDOWN-01: a different track picked during the teardown stands.
	@Test
	fun teardown01ADifferentTrackPickedDuringTheTeardownStands() =
		runTest {
			val run = Scenario(this) { select(it, index = 2) }
			run.select(index = 1)
			run.select(index = null)
			advanceUntilIdle()

			assertEquals(OTHER_URL, run.plugin.subtitle(), "the finished teardown wrote over the newer track pick")
		}

	// TEARDOWN-02: captions turned off again during the teardown stay off.
	@Test
	fun teardown02ASecondOffDuringTheTeardownLeavesNothingLoaded() =
		runTest {
			val run = Scenario(this) { select(it, index = null) }
			run.select(index = 1)
			run.select(index = null)
			advanceUntilIdle()

			assertNull(run.plugin.subtitle(), "a url survived an off that came after it")
		}

	// TEARDOWN-03: no overlap. Off finishes, then on: the pick stands.
	@Test
	fun teardown03AnOnAfterAFinishedOffIsLoaded() =
		runTest {
			val run = Scenario(this) { }
			run.select(index = 1)
			run.select(index = null)
			advanceUntilIdle()
			assertNull(run.plugin.subtitle(), "off did not clear the url")

			run.select(index = 1)
			advanceUntilIdle()

			assertEquals(ASS_URL, run.plugin.subtitle(), "the pick after a finished teardown did not stand")
		}

	// TEARDOWN-04: the pick comes first, the teardown second. Off wins.
	@Test
	fun teardown04AnOffAfterAPickClearsThePick() =
		runTest {
			val run = Scenario(this) { }
			run.select(index = 1)
			advanceUntilIdle()
			assertEquals(ASS_URL, run.plugin.subtitle(), "the pick was not loaded")

			run.select(index = null)
			advanceUntilIdle()

			assertNull(run.plugin.subtitle(), "off did not clear the loaded pick")
		}

	private class Scenario(
		val player: ComposedPlayer,
		val plugin: SubtitlePlugin,
	) {
		fun select(index: Int?) = select(player, index)
	}

	// A player with a file that exists (a load that cannot fetch ends with no url),
	// and a renderer that runs [duringTeardown] when the teardown is inside libass.
	private suspend fun Scenario(
		scope: TestScope,
		duringTeardown: (ComposedPlayer) -> Unit,
	): Scenario {
		val player =
			ComposedPlayer(backend = null, fetcher = { _, _ -> FetchResponse(status = 200, body = SCRIPT) })
				.also { it.setup(PlayerConfig()) }
		val plugin =
			SubtitlePlugin(TeardownRenderer { duringTeardown(player) }).also {
				it.dispatcher = StandardTestDispatcher(scope.testScheduler)
			}
		player.addPlugin(plugin)
		player.emit(CoreEvents.Subtitles, SubtitlesPayload(tracks = TRACKS))
		return Scenario(player, plugin)
	}

	private class TeardownRenderer(
		private val onEmptyTrack: () -> Unit,
	) : AssRenderer {
		private var reentered: Boolean = false

		override fun addFont(
			name: String,
			data: ByteArray,
		): Unit = Unit

		override fun clearFonts(): Unit = Unit

		// Fires once, for the teardown's empty track: the newer decision lands mid-flight.
		override fun loadTrack(assContent: String) {
			if (assContent.isNotEmpty() || reentered) return
			reentered = true
			onEmptyTrack()
		}

		override fun storageSize(
			width: Int,
			height: Int,
		): Unit = Unit

		override fun storageSize(): AssSize? = null

		override fun frameSize(
			width: Int,
			height: Int,
		): Unit = Unit

		override fun render(timeMillis: Long): AssFrame? = null

		override fun release(): Unit = Unit
	}

	private companion object {
		const val SCRIPT = "[Script Info]\n[Events]\nDialogue: 0,0:00:00.00,0:00:05.00,Default,,0,0,0,,line"
		const val ASS_URL = "https://media.example.test/show/1/signs.ass"
		const val OTHER_URL = "https://media.example.test/show/1/full.ass"

		val TRACKS: List<Any?> =
			listOf(
				SubtitleTrack(
					id = "en-vtt",
					language = "en",
					label = "English",
					format = "vtt",
					url = "https://media.example.test/show/1/en.vtt",
				),
				SubtitleTrack(id = "en-ass", language = "en", label = "English (Signs)", format = "ass", url = ASS_URL),
				SubtitleTrack(id = "en-full", language = "en", label = "English (Full)", format = "ass", url = OTHER_URL),
			)

		fun select(
			player: ComposedPlayer,
			index: Int?,
		) {
			player.emit(CoreEvents.Subtitle, SubtitlePayload(track = index?.toDouble()))
		}
	}
}
