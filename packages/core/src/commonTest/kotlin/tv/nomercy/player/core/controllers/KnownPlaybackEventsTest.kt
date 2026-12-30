// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.core.controllers

import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.media.PlaylistItem
import tv.nomercy.player.core.player.PlayState
import tv.nomercy.player.core.ports.CanonicalBackendEvent
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeMediaBackend
import tv.nomercy.player.testing.TestItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

class KnownPlaybackEventsTest {
	private val film = TestItem("film", "https://example.com/film.m3u8")
	private val backend =
		object : FakeMediaBackend() {
			override suspend fun load(
				url: String,
				opts: LoadOptions,
			) {
				fire(CanonicalBackendEvent.LOAD_START)
				super.load(url, opts)
			}
		}

	private data class EditableFilm(
		override val id: String,
		override val url: String,
		override var title: String?,
	) : PlaylistItem {
		override fun snapshot(): EditableFilm = copy()
	}

	// events-and-options/config-copy
	@Test
	fun editingTheReturnedDescriptionLeavesThePlayingTitleAlone() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.queue(listOf(EditableFilm(film.id, film.url, "Lake")))
			player.setup()
			player.play()

			val description = assertNotNull(player.item())
			assertEquals("Lake", description.title)
			assertIs<EditableFilm>(description)
			description.title = "Hill"

			assertEquals("Lake", player.item()?.title)
		}

	// events-and-options/locale-once
	@Test
	fun selectingTheSameLanguageAgainAnnouncesOnlyTheFirstChange() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.setup()
			val changes = mutableListOf<String>()
			player.on(CoreEvents.Language) { changes += it.lang }

			player.language("nl")
			player.language("nl")

			assertEquals("nl", player.language())
			assertEquals(listOf("nl"), changes)
		}

	// events-and-options/nested-order
	@Test
	fun aSecondListenerHearsTheOriginalEventBeforeTheNestedOne() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			val heard = mutableListOf<Double>()
			player.on(CoreEvents.Duration) { if (it == 10.0) player.emit(CoreEvents.Duration, 20.0) }
			player.on(CoreEvents.Duration) { heard += it }

			player.emit(CoreEvents.Duration, 10.0)

			assertEquals(listOf(10.0, 20.0), heard)
		}

	// events-and-options/closed-listeners
	@Test
	fun disposalStopsExistingListenersAndRejectsNewOnes() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.setup()
			val heard = mutableListOf<String>()
			player.on(CoreEvents.Duration) { heard += "original $it" }
			player.emit(CoreEvents.Duration, 10.0)
			player.dispose()
			val remaining = player.context.emitter.listenerCount()
			player.on(CoreEvents.Duration) { heard += "late $it" }
			player.emit(CoreEvents.Duration, 20.0)

			assertEquals(listOf("original 10.0"), heard)
			assertEquals(remaining, player.context.emitter.listenerCount())
		}

	// events-and-options/load-order
	@Test
	fun loadingReachesTheAppBeforeTheFirstProgressUpdate() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			val seen = mutableListOf<String>()
			player.on(CoreEvents.BackendLoading) { seen += "loading" }
			player.on(CoreEvents.Progress) { seen += "progress" }
			player.setup()
			player.load(film)
			player.play()
			backend.currentTimeValue = 2.0
			backend.fire(CanonicalBackendEvent.TIME_UPDATE)

			assertEquals(listOf("loading", "progress"), seen)
		}

	// events-and-options/play-state
	@Test
	fun playAndPauseListenersReadTheStateTheyWereToldAbout() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			player.queue(listOf(film))
			player.setup()
			val states = mutableListOf<Pair<String, PlayState>>()
			player.on(CoreEvents.Play) { states += "play" to player.playState() }
			player.on(CoreEvents.Pause) { states += "pause" to player.playState() }

			player.play()
			player.pause()

			assertEquals(listOf("play" to PlayState.PLAYING, "pause" to PlayState.PAUSED), states)
		}

	// events-and-options/transition
	@Test
	fun onlyASeekToAnotherTitleAnnouncesAnItemChange() =
		runTest {
			val player = ComposedPlayer(backend, scope = backgroundScope)
			val next = TestItem("next", "https://example.com/next.mp4")
			player.queue(listOf(film, next))
			player.setup()
			player.play()
			val seen = mutableListOf<String?>()
			player.on(CoreEvents.Item) { seen += it.item?.id }

			player.time(12.0)
			assertEquals(12.0, backend.currentTime())
			assertEquals(emptyList(), seen)
			player.seekToIndex(2)
			runCurrent()

			assertEquals(listOf<String?>(next.id), seen)
			assertEquals(next.url, backend.loadedUrls.last())
		}
}
