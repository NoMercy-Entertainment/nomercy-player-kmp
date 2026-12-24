// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.ComposedPlayer
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.PlayerErrorEvent
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.events.SubtitlesPayload
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.FetchResponse
import tv.nomercy.player.core.ports.SubtitleTrack
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The named plugin cases shared with web that are about starting and stopping. */
@OptIn(ExperimentalCoroutinesApi::class)
class PluginLifecycleTest {
	// plugin/dispose-during-create-leaks-nothing
	@Test
	fun disposeDuringCreateLeaksNothing() =
		runTest {
			val rig = rig()
			rig.choose(FULL)

			rig.plugin.dispose()
			advanceUntilIdle()

			rig.assertNothingLeft("during creation")
			assertEquals(emptyList(), rig.requested, "a disposed plugin still fetched")
		}

	// plugin/dispose-at-every-await
	@Test
	fun disposeAtEveryAwaitLeaksNothing() =
		runTest {
			for (stage in listOf(FULL, MANIFEST, FONT)) {
				val rig = rig(held = stage)
				val loading = launch { rig.plugin.load(FULL, MANIFEST) }
				advanceUntilIdle()
				assertEquals(stage, rig.requested.last(), "the load never waited here")

				rig.plugin.dispose()
				rig.gate.complete(Unit)
				loading.join()
				advanceUntilIdle()

				rig.assertNothingLeft(stage)
			}
		}

	// plugin/unsubscribes-every-renderer-handler
	@Test
	fun aDisposedPluginHearsNeitherThePlayerNorTheEngine() =
		runTest {
			val rig = rig(held = FULL, status = MISSING)
			rig.choose(FULL)
			runCurrent()

			rig.plugin.dispose()
			rig.gate.complete(Unit)
			rig.choose(SIGNS)
			advanceUntilIdle()

			assertEquals(listOf(FULL), rig.requested, "a selection reached a disposed plugin")
			assertEquals(emptyList(), rig.heard, "the engine still reports through a disposed plugin")
		}

	// plugin/superseded-load-is-not-an-error
	@Test
	fun aReplacedLoadIsNotAnError() =
		runTest {
			val rig = rig(held = FULL)
			val replaced = launch { rig.plugin.load(FULL, null) }
			runCurrent()

			assertTrue(rig.plugin.load(SIGNS, null))
			rig.gate.complete(Unit)
			replaced.join()

			assertEquals(emptyList(), rig.errors)
			assertEquals(SIGNS, rig.plugin.subtitle())
		}

	private suspend fun TestScope.rig(
		held: String? = null,
		status: Int = OK,
	): Rig =
		Rig(held, status).also {
			it.plugin.dispatcher = StandardTestDispatcher(testScheduler)
			it.start()
		}

	private class Rig(
		private val held: String?,
		private val status: Int,
	) {
		val gate = CompletableDeferred<Unit>()
		val requested = mutableListOf<String>()
		val errors = mutableListOf<String>()
		val heard = mutableListOf<String>()
		private val renderer = RecordingRenderer()
		val plugin = AssSubtitlesPlugin(renderer)
		private val player = ComposedPlayer(backend = null, fetcher = { url, _ -> answer(url) })

		suspend fun start() {
			player.setup(PlayerConfig())
			player.on(CoreEvents.Error) { event: PlayerErrorEvent -> errors += event.code }
			for (event in listOf(CoreEvents.Error, CoreEvents.Warning, CoreEvents.PluginWarning)) {
				player.on(event) { heard += it.code }
			}
			player.addPlugin(plugin)
			player.emit(CoreEvents.Subtitles, SubtitlesPayload(tracks = TRACKS))
		}

		fun choose(url: String) {
			val index = TRACKS.indexOfFirst { it.url == url }
			player.emit(CoreEvents.Subtitle, SubtitlePayload(track = index.toDouble()))
		}

		fun assertNothingLeft(stage: String) {
			assertNull(plugin.subtitle(), "still selected: $stage")
			assertEquals("", renderer.content, "still drawing: $stage")
			assertEquals(1, renderer.calls.count { it == "release" }, "renderer releases: $stage")
			assertEquals("release", renderer.calls.last(), "used after its release: $stage")
		}

		private suspend fun answer(url: String): FetchResponse {
			requested += url
			if (url == held) gate.await()
			return when (url) {
				MANIFEST -> FetchResponse(status = OK, body = """[{"file":"negotiate.ttf"}]""")
				FONT -> FetchResponse(status = OK, bytes = fontWithNames("Font", "Font"))
				else -> FetchResponse(status = status, body = RAIL_ASS)
			}
		}
	}

	private companion object {
		const val OK = 200
		const val MISSING = 404
		const val FULL = "https://media.example.test/show/1/full.ass"
		const val SIGNS = "https://media.example.test/show/1/signs.ass"
		const val MANIFEST = "https://media.example.test/show/1/fonts/fonts.json"
		const val FONT = "https://media.example.test/show/1/fonts/negotiate.ttf"

		val TRACKS =
			listOf(FULL, SIGNS).map {
				SubtitleTrack(id = it, language = "en", label = it, format = "ass", url = it)
			}
	}
}
