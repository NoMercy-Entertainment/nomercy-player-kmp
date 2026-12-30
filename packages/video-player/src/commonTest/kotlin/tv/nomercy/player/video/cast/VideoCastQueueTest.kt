// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package tv.nomercy.player.video.cast

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.cast.receiver.ComposedPlayerReceiverPlayback
import tv.nomercy.player.video.cast.receiver.GoogleCastReceiverTransport
import tv.nomercy.player.video.cast.receiver.ReceiverSession
import tv.nomercy.player.video.cast.receiver.ReceiverStateEvent
import tv.nomercy.player.video.cast.receiver.projectReceiverState
import kotlin.test.Test
import kotlin.test.assertEquals

private fun address(
	number: Int,
	token: String = "first",
): String = "https://media.example.com/show/$number.mpd?token=$token"

private fun episode(
	number: Int,
	token: String = "first",
): GoogleCastLoad = GoogleCastLoad(contentId = address(number, token), title = "Episode $number")

private fun season(start: Int): GoogleCastLoad =
	episode(start + 1).copy(queue = listOf(episode(1), episode(2), episode(3)), queueIndex = start)

// The fake engine does not move to the start position of a load, so it is kept here.
private class StartRecordingBackend : FakeVideoBackend() {
	var startedAtMs: Long = 0L

	override suspend fun load(
		url: String,
		opts: LoadOptions,
	) {
		startedAtMs = opts.startPositionMs
		super.load(url, opts)
	}
}

// A television of this library, and every queue it announced.
private class Television(
	private val scope: TestScope,
) {
	private val cast = FakeGoogleCast()
	val backend = StartRecordingBackend()
	val player = NMVideoPlayer(backend, backend, scope = scope.backgroundScope)
	val announced: MutableList<List<String?>> = mutableListOf()

	init {
		val session = ReceiverSession(ComposedPlayerReceiverPlayback(player, scope.backgroundScope))
		GoogleCastReceiverTransport(cast.tv, scope.backgroundScope).start(session::handle)
		player.on(CoreEvents.Queue) { change -> announced += change.items.map { it.title } }
	}

	suspend fun setup() {
		player.setup(PlayerConfig())
		scope.runCurrent()
	}

	fun load(load: GoogleCastLoad) {
		cast.tvEvents?.onLoad(load) {}
		scope.runCurrent()
	}

	fun titles(): List<String?> = player.queue().map { it.title }

	fun state(): ReceiverStateEvent = projectReceiverState(player)
}

private val wholeSeason = listOf("Episode 1", "Episode 2", "Episode 3")

/** A cast load and the television's queue. */
class VideoCastQueueTest {
	private fun onTelevision(test: TestScope.(Television) -> Unit) =
		runTest {
			val television = Television(this)
			television.setup()
			test(television)
		}

	private fun Television.shows(
		titles: List<String>,
		playing: Int,
		announcements: Int,
	) {
		assertEquals(titles, titles())
		assertEquals("Episode ${playing + 1}".takeIf { titles.size > 1 } ?: titles.single(), player.item()?.title)
		assertEquals(titles.size, state().playlistLength)
		assertEquals(if (titles.size > 1) playing else 0, state().playlistActiveIndex)
		assertEquals(announcements, announced.size)
		assertEquals(titles, announced.last())
	}

	// casting/unplayable-items
	@Test
	fun missingAddressesBeforeTheSelectedEpisodeMoveItsIndexBack() =
		onTelevision { television ->
			val queue = listOf(episode(1).copy(contentId = ""), episode(2), episode(3))
			television.load(episode(3).copy(queue = queue, queueIndex = 2))

			assertEquals(listOf("Episode 2", "Episode 3"), television.titles())
			assertEquals(address(3), television.player.item()?.url)
			assertEquals(1, television.state().playlistActiveIndex)
		}

	// casting/empty-transfer
	@Test
	fun aQueueWithoutAddressesLeavesNoEpisodeSelected() =
		onTelevision { television ->
			val missing = episode(1).copy(contentId = "")
			television.load(missing.copy(queue = listOf(missing, episode(2).copy(contentId = ""))))

			assertEquals(emptyList(), television.titles())
			assertEquals(null, television.player.item())
		}

	// cast-behavior 20
	@Test
	fun aLoadWithAQueueGivesTheTelevisionTheWholeQueueAtItsItem() =
		onTelevision { television ->
			television.load(season(start = 1))

			television.shows(wholeSeason, playing = 1, announcements = 1)
			assertEquals("Episode 3", television.player.peekNext()?.title)
		}

	// cast-behavior 20
	@Test
	fun aLoadOfOneItemIsAQueueOfOne() =
		onTelevision { television ->
			television.load(season(start = 0))
			television.load(GoogleCastLoad(contentId = "https://media.example.com/film.mpd", title = "A film"))

			television.shows(listOf("A film"), playing = 0, announcements = 2)
		}

	// cast-behavior 20
	@Test
	fun theNextAndThePreviousItemOfTheQueueKeepTheQueue() =
		onTelevision { television ->
			television.load(season(start = 1))

			television.load(episode(3))
			television.shows(wholeSeason, playing = 2, announcements = 1)

			television.load(episode(2))
			television.shows(wholeSeason, playing = 1, announcements = 1)
		}

	// cast-behavior 20
	@Test
	fun theSameItemCastAgainKeepsTheQueueAndTakesTheNewPosition() =
		onTelevision { television ->
			television.load(season(start = 1))

			television.load(episode(2).copy(positionSeconds = 90.0))

			television.shows(wholeSeason, playing = 1, announcements = 1)
			assertEquals(90_000L, television.backend.startedAtMs)
		}

	// cast-behavior 20
	@Test
	fun aRenewedAddressOfAQueuedItemTakesItsPlace() =
		onTelevision { television ->
			television.load(season(start = 1))

			television.load(episode(2, token = "second"))

			television.shows(wholeSeason, playing = 1, announcements = 2)
			assertEquals(address(2, "second"), television.player.item()?.url)
		}
}
