// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals

class KnownSourceSelectionTest {
	private val stream = TestItem("live", "https://example.com/live.m3u8", "Live program")
	private val film = TestItem("film", "https://example.com/film.mp4", "Feature film")

	private suspend fun TestScope.prepared(engine: FakeMediaBackend): ComposedPlayer {
		val player = ComposedPlayer(engine, scope = backgroundScope, storage = InMemoryStorage())
		player.setup()
		player.queue(listOf(stream, film))
		return player
	}

	// start/negative
	@Test
	fun aNegativeInitialMoviePositionOpensAtZero() =
		runTest {
			val engine = FakeMediaBackend()
			val player = prepared(engine)
			player.playItem(film.id, LoadOptions(startPositionMs = -8_000))
			assertEquals(film.url, engine.loadedUrls.single())
			assertEquals(0L, engine.loadedOptions.single().startPositionMs)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// queue/source-switch
	@Test
	fun switchingBetweenAStreamAndAFilePlaysOnlyTheSelectedSource() =
		runTest {
			val engine = FakeMediaBackend()
			val player = prepared(engine)
			val heard = mutableListOf<Pair<String?, String>>()
			player.on(CoreEvents.Playing) { heard += player.item()?.title to engine.loadedUrls.last() }
			val selections = listOf(stream, film, stream, film)
			for (item in selections) player.item(item.id, autoplay = true)
			assertEquals(selections.map { it.title to it.url }, heard)
			assertEquals(PlayState.PLAYING, player.playState())
		}

	// queue/stale-events
	@Test
	fun aSupersededStreamCannotChangeTheTitleOrReportPlayback() =
		runTest {
			val engine = GatedLoadBackend()
			val player = prepared(engine)
			val events = mutableListOf<String>()
			player.on(CoreEvents.Playing) { events += "playing" }
			player.on(CoreEvents.Ended) { events += "ended" }
			player.on(CoreEvents.Play) { events += "play" }
			val old = launch(start = CoroutineStart.UNDISPATCHED) { player.item(stream.id, true) }
			val current = launch(start = CoroutineStart.UNDISPATCHED) { player.item(film.id, false) }
			assertEquals(film.title, player.item()?.title)
			player.on(CoreEvents.Item) { events += "item ${it.item?.title}" }
			engine.fire(CanonicalBackendEvent.PLAY)
			engine.fire(CanonicalBackendEvent.PLAYING)
			engine.fire(CanonicalBackendEvent.ENDED)
			engine.gate(stream.url).complete(Unit)
			engine.gate(film.url).complete(Unit)
			old.join()
			current.join()
			assertEquals(emptyList(), events)
			assertEquals(film.title, player.item()?.title)
			player.play()
			assertEquals(listOf("play", "playing"), events)
		}
}
