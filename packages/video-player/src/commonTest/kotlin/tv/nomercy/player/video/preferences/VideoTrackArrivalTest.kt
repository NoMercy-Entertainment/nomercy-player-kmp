// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.preferences

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.SubtitlesPayload
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.ports.LoadOptions
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.AudioTracksChange
import tv.nomercy.player.video.VideoEvents
import kotlin.test.Test
import kotlin.test.assertEquals

internal class VideoTrackArrivalTest : VideoPreferencesScene() {
	@Test
	fun aFreshPlayerRequestsTheSavedLanguageOnItsFirstLoad() =
		runTest {
			val storage = InMemoryStorage()
			val first = rig(storage = storage)
			first.backend.audio = listOf(audioDutch, audioEnglish)
			first.player.audioTrack(audioEnglish)
			first.plugin.awaitWrites()
			first.player.dispose()

			val requests = mutableListOf<String?>()
			val backend =
				object : FakeVideoBackend() {
					override suspend fun load(
						url: String,
						opts: LoadOptions,
					) {
						requests += opts.preferredAudioLanguage
						super.load(url, opts)
					}
				}
			backend.audio = listOf(audioEnglish, audioDutch)
			val reopened = rig(storage = storage, backend = backend)
			try {
				reopened.player.play()
				assertEquals(listOf<String?>("eng"), requests)
			} finally {
				reopened.player.dispose()
			}
		}

	@Test
	fun mainLosslessAudioWinsUntilTheViewerChoosesDescription() =
		runTest {
			val rig = rig()
			val description = audioEnglish.copy(id = "description", label = "Audio Description")
			val main = audioEnglish.copy(id = "main", label = "Main", codec = "flac")
			val commentary = audioEnglish.copy(id = "comment", label = "Commentary", channels = 8)
			rig.backend.audio = listOf(commentary, description, audioEnglish, main)
			try {
				rig.plugin.rememberAudioLanguage("eng")
				rig.plugin.restore()
				assertEquals(main, rig.player.audioTrack())
				rig.player.audioTrack(description)
				rig.plugin.awaitWrites()
				rig.backend.audio = rig.backend.audio.reversed()
				rig.backend.chosenAudio = main
				rig.plugin.restore()
				assertEquals(description, rig.player.audioTrack())
			} finally {
				rig.player.dispose()
			}
		}

	@Test
	fun aTrackListThatArrivesAfterMediaReadyStillGetsTheSavedLanguage() =
		runTest {
			val rig: Rig = rig()
			rig.backend.audio = listOf(audioEnglish, audioDutch)
			rig.player.audioTrack(audioEnglish)
			rig.plugin.awaitWrites()

			// A new item, whose tracks the engine has not parsed yet.
			rig.backend.audio = emptyList()
			rig.player.emit(CoreEvents.Item, ItemChange(rig.player.item(), rig.player.index()))
			rig.player.emit(CoreEvents.MediaReady, Unit)
			rig.plugin.awaitWrites()

			// The engine parses them and starts on the file's own default, which on
			// an anime episode is the Japanese dub and not what the viewer picked.
			// Its own selection is not made through the setter — `audioTrack` is
			// emitted by that setter and by nothing else — so the list changing
			// under the player IS the engine settling on its default.
			rig.backend.audio = listOf(audioJapanese, audioEnglish)
			rig.player.emit(CoreEvents.Time, TimeUpdate(0.5, 1400.0, 0.0))
			rig.plugin.awaitWrites()

			assertEquals(
				"eng",
				rig.player.audioTrack()?.language,
				"the restore gave up on the empty list and never came back",
			)

			rig.backend.chosenAudio = audioJapanese
			rig.player.emit(CoreEvents.Time, TimeUpdate(1.0, 1400.0, 0.0))
			rig.plugin.awaitWrites()
			assertEquals(audioJapanese, rig.player.audioTrack())
		}

	@Test
	fun aSubtitleListThatArrivesAfterTheAudioListStillGetsTheSavedLanguage() =
		runTest {
			val rig: Rig = rig()
			rig.backend.subtitleTracks = listOf(english, dutch)
			rig.player.subtitle(dutch)
			rig.plugin.awaitWrites()

			rig.backend.subtitleTracks = emptyList()
			rig.backend.audio = emptyList()
			rig.player.emit(CoreEvents.Item, ItemChange(rig.player.item(), rig.player.index()))
			rig.player.emit(CoreEvents.MediaReady, Unit)
			rig.plugin.awaitWrites()

			// Audio parses first. Subtitles are still a tick behind.
			rig.backend.audio = listOf(audioJapanese, audioEnglish)
			rig.player.emit(CoreEvents.Time, TimeUpdate(0.5, 1400.0, 0.0))
			rig.plugin.awaitWrites()

			// Subtitles parse, and the engine starts on the file's own default. Its
			// own choice is not made through the setter and announces nothing, so it
			// is written straight onto the backend.
			rig.backend.subtitleTracks = listOf(german, english, dutch)
			rig.backend.chosenSubtitle = german
			rig.player.emit(CoreEvents.Time, TimeUpdate(1.0, 1400.0, 0.0))
			rig.plugin.awaitWrites()

			assertEquals(
				"nld",
				rig.player.subtitle()?.language,
				"the audio list answered the subtitle restore and it never came back",
			)
		}

	@Test
	fun aPickMadeAfterTheListWasAnnouncedOutOfOrderIsStillSaved() =
		runTest {
			val rig: Rig = rig()
			rig.backend.audio = listOf(audioJapanese, audioEnglish)
			rig.player.audioTrack(audioJapanese)
			rig.plugin.awaitWrites()

			// The cursor moves while the engine has nothing parsed yet, so the
			// restore this item is owed cannot run and goes on being owed.
			rig.backend.audio = emptyList()
			rig.player.emit(CoreEvents.Item, ItemChange(rig.player.item(), rig.player.index()))
			rig.plugin.awaitWrites()

			// The list appears without an announcement, and the viewer picks English
			// from it. A guard that waits for the restore before it will trust a
			// selection drops this one and keeps the old language for ever.
			rig.backend.audio = listOf(audioJapanese, audioEnglish)
			rig.player.audioTrack(audioEnglish)
			rig.plugin.awaitWrites()
			assertEquals("eng", rig.plugin.savedAudioLanguage(), "the viewer's pick was never written down")

			// The engine announces the new item's list, and only then does the cursor
			// move arrive.
			rig.player.emit(VideoEvents.AudioTracks, AudioTracksChange(emptyList()))
			rig.plugin.awaitWrites()
			rig.player.emit(CoreEvents.Item, ItemChange(rig.player.item(), rig.player.index()))
			// The item has settled before anyone touches the menu.
			rig.plugin.awaitWrites()

			// The viewer opens the menu and picks English.
			rig.player.audioTrack(audioEnglish)
			rig.plugin.awaitWrites()
			rig.plugin.awaitWrites()

			// A new item, whose engine starts on its own default.
			rig.player.emit(CoreEvents.Item, ItemChange(rig.player.item(), rig.player.index()))
			rig.backend.audio = listOf(audioJapanese, audioEnglish)
			assertEquals("eng", rig.player.audioTrack()?.language, "STAGE-tracks")
			rig.player.emit(CoreEvents.MediaReady, Unit)
			rig.plugin.awaitWrites()
			assertEquals("eng", rig.player.audioTrack()?.language, "STAGE-ready")

			assertEquals(
				"eng",
				rig.player.audioTrack()?.language,
				"the viewer's own pick was dropped as the engine's default",
			)
		}

	@Test
	fun theNextEpisodeRestoresBothManualChoicesAcrossReorderedLists() =
		runTest {
			val rig = rig()
			try {
				rig.backend.audio = listOf(audioJapanese, audioEnglish)
				rig.backend.subtitleTracks = listOf(english, dutch)
				rig.player.audioTrack(audioEnglish)
				rig.player.subtitle(dutch)
				rig.plugin.awaitWrites()
				rig.player.emit(CoreEvents.Item, ItemChange(rig.player.item(), rig.player.index()))
				rig.backend.audio = listOf(audioEnglish, audioJapanese)
				rig.backend.subtitleTracks = listOf(dutch, english)
				rig.backend.chosenAudio = audioJapanese
				rig.backend.chosenSubtitle = english
				rig.player.emit(CoreEvents.MediaReady, Unit)
				rig.plugin.awaitWrites()
				assertEquals(audioEnglish, rig.player.audioTrack())
				assertEquals(dutch, rig.player.subtitle())
			} finally {
				rig.player.dispose()
			}
		}

	@Test
	fun theNextEpisodeGetsTheRestoreEvenThoughTheOldListWasStillThere() =
		runTest {
			val rig: Rig = rig()
			rig.backend.audio = listOf(audioJapanese, audioEnglish)
			rig.player.audioTrack(audioEnglish)
			rig.plugin.awaitWrites()

			// The cursor moves to the next episode. Nothing has been torn down yet,
			// so the outgoing item's tracks are still what the engine reports.
			rig.player.emit(CoreEvents.Item, ItemChange(rig.player.item(), rig.player.index()))
			rig.plugin.awaitWrites()

			// The new source finishes loading and the engine settles on the dub the
			// file declares. Set on the backend, not through the setter: an engine
			// choosing its own default announces nothing.
			rig.backend.chosenAudio = audioJapanese
			// The payload is the announcement; the plugin reads the list off the
			// player, which is where the new item's tracks now are.
			rig.player.emit(VideoEvents.AudioTracks, AudioTracksChange(emptyList()))
			// Joined per event: `remember` keeps only the LAST handle, so awaiting
			// once after both emits can return while the first is still running.
			rig.plugin.awaitWrites()
			rig.player.emit(CoreEvents.MediaReady, Unit)
			rig.plugin.awaitWrites()
			assertEquals(
				"eng",
				rig.player.audioTrack()?.language,
				"the next episode opened in the file's dub, so the restore was spent on the old item's list",
			)
		}

	@Test
	fun aListAnnouncedAfterTheItemSettledSelectsNothing() =
		runTest {
			val rig: Rig = rig()
			rig.backend.audio = listOf(audioJapanese, audioEnglish)
			rig.player.audioTrack(audioEnglish)
			rig.plugin.awaitWrites()

			// The item settles: the want is raised and the announcement answers it.
			rig.player.emit(CoreEvents.Item, ItemChange(rig.player.item(), rig.player.index()))
			rig.plugin.awaitWrites()
			rig.player.emit(VideoEvents.AudioTracks, AudioTracksChange(emptyList()))
			rig.plugin.awaitWrites()

			var announced = 0
			rig.player.on(CoreEvents.AudioTrack) { announced++ }

			// The viewer switches to Japanese, and the engine publishes its list
			// again while it is still reporting English.
			rig.backend.chosenAudio = audioEnglish
			rig.plugin.rememberAudioLanguage("jpn")
			rig.player.emit(VideoEvents.AudioTracks, AudioTracksChange(emptyList()))
			rig.plugin.awaitWrites()

			assertEquals(0, announced, "the announcement after a switch selected a track of its own")
		}

	// And the caption half of that one.
	@Test
	fun aSubtitleListAnnouncedAfterTheItemSettledSelectsNothing() =
		runTest {
			val rig: Rig = rig()
			rig.backend.subtitleTracks = listOf(english, dutch)
			rig.player.subtitle(english)
			rig.plugin.awaitWrites()

			rig.player.emit(CoreEvents.Item, ItemChange(rig.player.item(), rig.player.index()))
			rig.plugin.awaitWrites()
			rig.player.emit(CoreEvents.Subtitles, SubtitlesPayload(emptyList()))
			rig.plugin.awaitWrites()

			// The viewer switches to Dutch, and the engine has not caught up: it
			// still reports English while the list is published again.
			rig.player.subtitle(dutch)
			rig.plugin.awaitWrites()
			rig.backend.chosenSubtitle = english

			var announced = 0
			rig.player.on(CoreEvents.Subtitle) { announced++ }

			rig.player.emit(CoreEvents.Subtitles, SubtitlesPayload(emptyList()))
			rig.plugin.awaitWrites()

			assertEquals(0, announced, "the announcement after a switch selected a caption of its own")
		}
}
