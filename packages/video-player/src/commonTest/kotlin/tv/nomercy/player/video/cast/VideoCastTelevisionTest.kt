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
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.plugins.cast.CastConfig
import tv.nomercy.player.core.plugins.cast.GoogleCastLoad
import tv.nomercy.player.core.plugins.cast.GoogleCastSession
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.cast.receiver.ComposedPlayerReceiverPlayback
import tv.nomercy.player.video.cast.receiver.GoogleCastReceiverTransport
import tv.nomercy.player.video.cast.receiver.ReceiverSession
import tv.nomercy.player.video.cast.receiver.ReceiverStateEvent
import tv.nomercy.player.video.cast.receiver.projectReceiverState
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals

private data class SharedFilm(
	override val id: String = "film",
	override val url: String = "/films/film.mpd",
	override val title: String? = "A film",
	override val durationSeconds: Double? = null,
	override val progress: WatchProgress? = null,
	override val subtitles: List<SubtitleTrack> =
		listOf(
			SubtitleTrack("s-en", "en", "English", url = "/subs/en.vtt"),
			SubtitleTrack("s-nl", "nl", "Dutch", url = "/subs/nl.ass"),
		),
) : VideoPlaylistItem

// A phone and a television of this library, each with its own player.
private class Home(
	private val scope: TestScope,
) {
	val cast = FakeGoogleCast()
	val phone: NMVideoPlayer = player()
	val television: NMVideoPlayer = player()
	private val receiver = GoogleCastReceiverTransport(cast.tv, scope.backgroundScope)

	init {
		val session = ReceiverSession(ComposedPlayerReceiverPlayback(television, scope.backgroundScope))
		receiver.start(session::handle)
	}

	private fun player(): NMVideoPlayer {
		val backend = FakeVideoBackend()
		return NMVideoPlayer(backend, backend, scope = scope.backgroundScope)
	}

	suspend fun cast(chosen: Int?) {
		phone.setup(PlayerConfig(baseUrl = "https://media.example.com"))
		television.setup(PlayerConfig())
		phone.queue(listOf(SharedFilm()))
		phone.load(SharedFilm())
		scope.runCurrent()
		phone.subtitle(chosen?.let { phone.subtitles()[it] })
		val sender = GoogleCastSession(cast.sender, CastConfig(), scope.backgroundScope)
		phone.addPlugin(CastSenderPlugin(phone, scope.backgroundScope, sender))
		scope.runCurrent()
		cast.join()
		scope.runCurrent()
	}

	/** What the app of the television does when its player changes. */
	fun report(): ReceiverStateEvent {
		scope.runCurrent()
		val state: ReceiverStateEvent = projectReceiverState(television)
		receiver.broadcast(state)
		scope.runCurrent()
		return state
	}
}

/** The television of this library takes the tracks and the speed as the same calls do locally. */
class VideoCastTelevisionTest {
	// cast-behavior 19
	@Test
	fun theChosenSubtitleFileShowsOnTheTelevisionAtOnce() =
		runTest {
			val home = Home(this)
			home.cast(chosen = 1)
			runCurrent()

			assertEquals(listOf("English", "Dutch"), home.television.subtitles().map { it.label })
			assertEquals("https://media.example.com/subs/nl.ass", home.television.subtitle()?.url)
		}

	// cast-behavior 19
	@Test
	fun aSubtitlePickedOnThePhonePlaysOnTheTelevisionAndIsReportedBack() =
		runTest {
			val home = Home(this)
			home.cast(chosen = 0)
			home.report()

			home.phone.subtitle(home.phone.subtitles()[1])
			runCurrent()

			assertEquals("Dutch", home.television.subtitle()?.label)
			assertEquals(listOf(2L), home.report().activeTrackIds)
			assertEquals("Dutch", home.phone.subtitle()?.label)
		}

	// cast-behavior 19
	@Test
	fun subtitlesOffOnThePhoneIsOffOnTheTelevision() =
		runTest {
			val home = Home(this)
			home.cast(chosen = 0)
			home.report()
			assertEquals("English", home.television.subtitle()?.label)

			home.phone.subtitle(null)
			runCurrent()

			assertEquals(null, home.television.subtitle())
			assertEquals(emptyList(), home.report().activeTrackIds)
		}

	// cast-behavior 19
	@Test
	fun aSpeedPickedOnThePhonePlaysOnTheTelevisionAndIsReportedBack() =
		runTest {
			val home = Home(this)
			home.cast(chosen = null)
			home.report()

			home.phone.playbackRate(1.5)
			runCurrent()

			assertEquals(1.5, home.television.playbackRate())
			assertEquals(1.5, home.report().playbackRate)
			assertEquals(1.5, home.phone.playbackRate())
		}
}
