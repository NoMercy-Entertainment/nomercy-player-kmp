// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome.menus

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.runBlocking
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitlesPayload
import tv.nomercy.player.core.ports.QualityLevel
import tv.nomercy.player.core.ports.SubtitleTrack
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.chrome.ChromeTestItem
import tv.nomercy.player.video.ui.chrome.RecordingVideoBackend
import tv.nomercy.player.video.ui.chrome.rememberChromeState
import kotlin.test.Test
import kotlin.test.assertNotEquals

@OptIn(ExperimentalTestApi::class)
internal class KnownTrackMenuJvmTest {
	private val low = RecordingVideoBackend.LEVELS.first()
	private val high = RecordingVideoBackend.LEVELS.last()
	private var levels = listOf(low, high)
	private var captions = listOf(SubtitleTrack("one", "en", "English"))
	private val external = SubtitleTrack("extra", "nl", "Dutch", url = "https://example.com/nl.vtt")
	private val engine =
		object : RecordingVideoBackend() {
			override fun qualityLevels(): List<QualityLevel> = levels

			override fun subtitleTracks(): List<SubtitleTrack> = captions
		}
	private val player = NMVideoPlayer(engine, engine)

	private fun ComposeUiTest.withMenu(
		page: MenuState,
		extra: SubtitleTrack? = null,
		check: ComposeUiTest.() -> Unit,
	) {
		val commands = RecordingMenuCommands()
		runBlocking {
			player.setup()
			player.queue(listOf(ChromeTestItem(title = "Film", url = "https://example.com/film.mp4")))
			if (extra != null) player.addSubtitleTrack(extra)
		}
		try {
			setContent { SettingsMenu(rememberChromeState(player), commands, page, onMenuChange = {}) }
			waitForIdle()
			check()
		} finally {
			runBlocking { player.dispose() }
		}
	}

	private fun ComposeUiTest.row(level: QualityLevel) = onNodeWithContentDescription(qualityLabel(level))

	// quality/menu
	@Test
	fun automaticAndBothAvailableLevelsAreShownTogether() =
		runComposeUiTest {
			withMenu(MenuState.Quality) {
				onNodeWithTag(ROW_AUTO).assertIsDisplayed().assertIsSelected()
				row(low).assertIsDisplayed().assertIsNotSelected()
				row(high).assertIsDisplayed().assertIsNotSelected()
			}
		}

	// quality/duplicates
	@Test
	fun equalPicturesAtDifferentBitratesHaveDistinctLabels() {
		assertNotEquals(qualityLabel(high), qualityLabel(high.copy(bitrate = low.bitrate)))
	}

	// quality/early-selection
	@Test
	fun aChoiceBeforeTheListChecksTheMatchingRowWhenItArrives() =
		runComposeUiTest {
			levels = emptyList()
			withMenu(MenuState.Quality) {
				runOnIdle { player.quality(high) }
				row(high).assertDoesNotExist()
				runOnIdle {
					levels = listOf(low, high)
					player.emit(CoreEvents.MediaReady, Unit)
				}
				row(high).assertIsSelected()
				row(low).assertIsNotSelected()
				onNodeWithTag(ROW_AUTO).assertIsNotSelected()
			}
		}

	// quality/lost-level
	@Test
	fun automaticIsCheckedWhenTheEngineDropsAnUnavailableChoice() =
		runComposeUiTest {
			withMenu(MenuState.Quality) {
				runOnIdle { player.quality(high) }
				row(high).assertIsSelected()
				runOnIdle {
					levels = listOf(low)
					engine.quality(null)
					player.emit(CoreEvents.MediaReady, Unit)
				}
				onNodeWithTag(ROW_AUTO).assertIsSelected()
				row(high).assertDoesNotExist()
			}
		}

	// tracks/dynamic-list
	@Test
	fun anOpenCaptionMenuReplacesTheOldLanguageWhenTheListChanges() =
		runComposeUiTest {
			withMenu(MenuState.Subtitle) {
				val previous = subtitleLabel(captions.single(), 0, "en")
				onNodeWithContentDescription(previous).assertIsDisplayed()
				runOnIdle {
					captions = listOf(external.copy(url = null))
					player.emit(CoreEvents.Subtitles, SubtitlesPayload(captions))
				}
				onNodeWithContentDescription(previous).assertDoesNotExist()
				onNodeWithContentDescription(subtitleLabel(captions.single(), 0, "en")).assertIsDisplayed()
			}
		}

	// tracks/removed-captions
	@Test
	fun removingAnExternalCaptionTakesItsRowOutOfTheOpenMenu() =
		runComposeUiTest {
			val label = subtitleLabel(external, 1, "en")
			withMenu(MenuState.Subtitle, extra = external) {
				onNodeWithContentDescription(label).assertIsDisplayed()
				runOnIdle { runBlocking { player.removeSubtitleTrack(external.id) } }
				onNodeWithContentDescription(label).assertDoesNotExist()
				onNodeWithContentDescription(subtitleLabel(captions.single(), 0, "en")).assertIsDisplayed()
			}
		}
}
