// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.preferences

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import tv.nomercy.player.core.controllers.InMemoryStorage
import tv.nomercy.player.core.events.AudioTrackPayload
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.ItemChange
import tv.nomercy.player.core.events.SubtitlePayload
import tv.nomercy.player.core.events.TimeUpdate
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.item.VideoPlaylistItem
import tv.nomercy.player.video.item.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal class VideoPreferencesPluginTest : VideoPreferencesScene() {
	@Test
	fun theSubtitleThatComesBackIsTheSavedLANGUAGEEvenAfterItMoves() =
		runTest {
			val rig: Rig = rig()
			rig.backend.subtitleTracks = listOf(english, dutch, german)
			rig.player.subtitle(dutch)
			rig.plugin.awaitWrites()

			// The same three, in the order a different device would report them.
			// Index one is now German; only a plugin matching on language finds Dutch.
			rig.backend.subtitleTracks = listOf(dutch, german, english)
			rig.plugin.restore()

			assertEquals("nld", rig.player.subtitle()?.language, "the restore followed the old index, not the language")
		}

	@Test
	fun aNearMatchRestoredOnATickIsNotAppliedAgainOnLaterTicks() =
		runTest {
			val storage = InMemoryStorage()
			val rig = rig(storage = storage)
			try {
				rig.plugin.awaitWrites()
				storage.set(SUBTITLE_KEY, """{"language":"eng","kind":"SDH","format":"ass"}""")
				rig.player.emit(CoreEvents.Item, ItemChange(rig.player.item(), rig.player.index()))
				rig.plugin.awaitWrites()

				rig.backend.subtitleTracks = listOf(german, englishFull)
				rig.backend.chosenSubtitle = german
				rig.player.emit(CoreEvents.Time, TimeUpdate(1.0, 60.0, 1.0 / 60.0))
				rig.plugin.awaitWrites()
				assertEquals(englishFull, rig.player.subtitle())

				rig.backend.chosenSubtitle = german
				rig.player.emit(CoreEvents.Time, TimeUpdate(2.0, 60.0, 2.0 / 60.0))
				rig.plugin.awaitWrites()

				assertEquals(german, rig.player.subtitle(), "the prior restore was still owed after settling")
			} finally {
				rig.player.dispose()
			}
		}

	@Test
	fun aSubtitleChoiceIsWrittenToTheStorageSuppliedToTheVideoPlayer() =
		runTest {
			val storage = InMemoryStorage()
			val rig = rig(storage = storage)
			try {
				rig.backend.subtitleTracks = listOf(english, dutch)
				rig.player.subtitle(dutch)
				rig.plugin.awaitWrites()

				assertEquals("nld", storage.getJSON(SUBTITLE_KEY, SavedSubtitle.serializer())?.language)
			} finally {
				rig.player.dispose()
			}
		}

	@Test
	fun aGoneVariantFallsBackToTheFullTrackBeforeASignTrackListedFirst() =
		runTest {
			val rig: Rig = rig()
			rig.backend.subtitleTracks = listOf(englishSdh)
			rig.player.subtitle(englishSdh)
			rig.plugin.awaitWrites()

			// Straight at the backend, so the sign track being on screen is not itself
			// recorded as a choice; the saved SDH would otherwise match what is current.
			rig.backend.subtitleTracks = listOf(englishSign, englishFull)
			rig.backend.chosenSubtitle = englishSign
			rig.plugin.restore()

			assertEquals("s-eng-full", rig.player.subtitle()?.id, "the restore took the sign track because it came first")
		}

	// The store a default pick poisoned before picks were marked: Signs, with no
	// marker that a viewer chose it. Every episode then restored the sign track.
	@Test
	fun aSavedSignKindNoViewerChoseComesBackAsTheFullTrack() =
		runTest {
			val storage = InMemoryStorage()
			val rig: Rig = rig(storage = storage)
			// The exact string the television held, under the plugin's own key.
			storage.set(SUBTITLE_KEY, """{"language":"eng","kind":"Signs","format":"ass"}""")

			rig.backend.subtitleTracks = listOf(englishFull, dutch, englishSign)
			rig.backend.chosenSubtitle = dutch
			rig.plugin.restore()

			assertEquals("s-eng-full", rig.player.subtitle()?.id, "a Signs kind nobody chose was restored")
		}

	// The other half: demoting the legacy value must not take a real choice away.
	@Test
	fun aSignTrackTheViewerTappedComesBackAsTheSignTrack() =
		runTest {
			val rig: Rig = rig()
			rig.backend.subtitleTracks = listOf(englishFull, dutch, englishSign)
			rig.player.subtitle(englishSign)
			rig.plugin.awaitWrites()

			rig.backend.chosenSubtitle = dutch
			rig.plugin.restore()

			assertEquals("s-eng-sign", rig.player.subtitle()?.id, "the viewer's own sign pick was demoted")
		}

	@Test
	fun aDefaultPickFromTheHostConfigIsNotWrittenAsTheViewersChoice() =
		runTest {
			val storage = InMemoryStorage()
			val rig: Rig = rig(storage = storage, config = PlayerConfig(defaultSubtitleLanguage = "eng"))
			rig.backend.subtitleTracks = listOf(englishSign, englishFull)

			val picked = CompletableDeferred<Unit>()
			rig.player.on(CoreEvents.Subtitle) { picked.complete(Unit) }
			rig.player.emit(CoreEvents.MediaReady, Unit)
			withContext(Dispatchers.Default) {
				withTimeout(PICK_TIMEOUT_MS) { picked.await() }
				// The write is launched by the plugin's own handler on the player's
				// scope, so it is given a moment to land before the store is read.
				kotlinx.coroutines.delay(SETTLE_MS)
			}
			rig.plugin.awaitWrites()

			assertNull(rig.plugin.savedSubtitle(), "the default pick was saved as if the viewer chose it")
		}

	@Test
	fun theAudioTrackThatComesBackIsTheSavedLanguageEvenAfterItMoves() =
		runTest {
			val rig: Rig = rig()
			rig.backend.audio = listOf(audioEnglish, audioDutch)
			rig.player.audioTrack(audioDutch)
			rig.plugin.awaitWrites()

			rig.backend.audio = listOf(audioDutch, audioEnglish)
			rig.plugin.restore()

			assertEquals("nld", rig.player.audioTrack()?.language, "the restore followed the old index, not the language")
		}

	// A language the new item does not have is left alone rather than guessed at.
	@Test
	fun aSavedLanguageTheNextItemDoesNotCarryChangesNothing() =
		runTest {
			val rig: Rig = rig()
			rig.backend.subtitleTracks = listOf(english, dutch)
			rig.player.subtitle(dutch)
			rig.plugin.awaitWrites()

			// German where Dutch used to be. An index-based restore takes it.
			rig.backend.subtitleTracks = listOf(english, german)
			rig.player.subtitle(english)
			rig.plugin.awaitWrites()
			rig.plugin.restore()

			assertEquals(
				"eng",
				rig.player.subtitle()?.language,
				"a missing language was substituted with whatever was at that index",
			)
		}

	// An engine that never announces its list must not be told the same thing
	// on every tick: the setter announces, and the chrome puts a notice on the
	// picture for each one — which is a track name that never goes away.
	@Test
	fun aTickDoesNotReSelectTheLanguageThatIsAlreadyPlaying() =
		runTest {
			val rig: Rig = rig()
			rig.backend.audio = listOf(audioJapanese, audioEnglish)
			rig.player.audioTrack(audioEnglish)
			rig.plugin.awaitWrites()

			var announced = 0
			rig.player.on(CoreEvents.AudioTrack) { announced++ }

			rig.player.emit(CoreEvents.Item, ItemChange(rig.player.item(), rig.player.index()))
			rig.plugin.awaitWrites()
			repeat(3) {
				rig.player.emit(CoreEvents.Time, TimeUpdate(it.toDouble(), 1400.0, 0.0))
				rig.plugin.awaitWrites()
			}

			assertEquals(0, announced, "the track already playing was selected again, once per tick")
		}

	// Saved English ASS, the item only has an English VTT sidecar. Each tick asked
	// whether the EXACT saved track played, got no, and picked the VTT again.
	@Test
	fun aTickDoesNotReSelectTheClosestSubtitleItAlreadyChose() =
		runTest {
			val rig: Rig = rig()
			rig.backend.subtitleTracks = listOf(englishAss, dutch)
			rig.player.subtitle(englishAss)
			rig.plugin.awaitWrites()

			rig.backend.subtitleTracks = emptyList()
			rig.backend.chosenSubtitle = null
			val announced = mutableListOf<Double?>()
			rig.player.on(CoreEvents.Subtitle) { announced += it.track }
			rig.player.queue(listOf(SidecarItem(subtitles = listOf(sidecarEnglish))))
			rig.plugin.awaitWrites()
			repeat(4) {
				rig.player.emit(CoreEvents.Time, TimeUpdate(it.toDouble(), 1400.0, 0.0))
				rig.plugin.awaitWrites()
			}

			assertEquals(sidecarEnglish.id, rig.player.subtitle()?.id, "the closest English track was not chosen")
			// Item change announces off before preferences restore the closest available track.
			assertEquals(listOf(null, 0.0), announced, "the closest track was selected again on every tick")
		}

	// What the viewer picked is what gets written down.
	//
	// A selection reaches the engine asynchronously — Media3 applies it on the
	// main thread and refreshes its cache after — so the track the player
	// reports while the event is being handled is still the OLD one. Saving
	// that stored the language being replaced, and the list announcement the
	// switch produces then restored it: the language changed back by itself.
	@Test
	fun theLanguageSavedIsTheOneChosenAndNotTheOneStillPlaying() =
		runTest {
			val rig: Rig = rig()
			rig.backend.audio = listOf(audioJapanese, audioEnglish)
			rig.backend.chosenAudio = audioJapanese
			rig.plugin.awaitWrites()

			// The engine has not caught up: it still answers Japanese while the
			// event names English at index one.
			rig.player.emit(CoreEvents.AudioTrack, AudioTrackPayload(id = 1.0))
			rig.plugin.awaitWrites()

			assertEquals(
				"eng",
				rig.plugin.savedAudioLanguage(),
				"the language being replaced was saved instead of the one chosen",
			)
		}

	// The caption half of the same lag.
	@Test
	fun theSubtitleSavedIsTheOneChosenAndNotTheOneStillShowing() =
		runTest {
			val rig: Rig = rig(backend = LaggingSubtitleBackend())
			rig.backend.subtitleTracks = listOf(english, dutch)
			rig.backend.chosenSubtitle = english
			rig.player.subtitle(dutch)
			rig.plugin.awaitWrites()

			rig.player.emit(CoreEvents.Subtitle, SubtitlePayload(track = 1.0))
			rig.plugin.awaitWrites()

			assertEquals(
				"nld",
				rig.plugin.savedSubtitle()?.language,
				"the caption being replaced was saved instead of the one chosen",
			)
		}

	@Test
	fun aRestoreTurnedOffLeavesTheTrackWhereTheItemPutIt() =
		runTest {
			val rig: Rig = rig(VideoPreferencesOptions(restoreSubtitle = false))
			rig.backend.subtitleTracks = listOf(english, dutch)
			rig.player.subtitle(dutch)
			rig.plugin.awaitWrites()

			rig.player.subtitle(english)
			rig.plugin.awaitWrites()
			rig.plugin.restore()

			assertEquals("eng", rig.player.subtitle()?.language, "the switch was drawn and read by nothing")
		}
}

private val englishAss = SubtitleTrack(id = "s-eng-ass", language = "eng", label = "English", format = "ass")
private val englishSdh = SubtitleTrack(id = "s-eng-sdh", language = "eng", label = "English (SDH)")
private val englishSign = SubtitleTrack(id = "s-eng-sign", language = "eng", label = "English (Signs)")
private val englishFull = SubtitleTrack(id = "s-eng-full", language = "eng", label = "English (Full)")
private val sidecarEnglish =
	SubtitleTrack(
		id = "sub:eng.full.vtt",
		language = "eng",
		label = "English",
		format = "vtt",
		url = "https://media.example.test/b/eng.full.vtt",
	)

// An engine that has not switched yet: it goes on reporting the track it showed.
private class LaggingSubtitleBackend : FakeVideoBackend() {
	override fun subtitleTrack(track: SubtitleTrack?) = Unit
}

private class SidecarItem(
	override val id: String = "b",
	override val url: String = "https://media.example.test/b.m3u8",
	override val title: String? = "B",
	override val durationSeconds: Double? = 1400.0,
	override val progress: WatchProgress? = null,
	override val subtitles: List<SubtitleTrack> = emptyList(),
) : VideoPlaylistItem

private const val PICK_TIMEOUT_MS = 5_000L
private const val SETTLE_MS = 200L

// The plugin's storage is namespaced by its id; this is the subtitle key in the
// player's root store, the same one the device preferences file holds.
private const val SUBTITLE_KEY = "nmplayer-video-preferences-subtitle"
