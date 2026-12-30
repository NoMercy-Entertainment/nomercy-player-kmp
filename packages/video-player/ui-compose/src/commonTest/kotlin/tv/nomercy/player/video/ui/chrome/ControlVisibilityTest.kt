// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.MuteChange
import tv.nomercy.player.core.events.VolumeChange
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.tv.TvChapter
import tv.nomercy.player.video.ui.chrome.menus.menuStrings
import tv.nomercy.player.video.ui.tv.tvChromeStrings
import kotlin.test.Test
import kotlin.test.assertEquals

class ControlVisibilityTest {
	private val dutch = "nl"
	private val strings = tvChromeStrings(dutch)
	private val player = NMVideoPlayer(RecordingVideoBackend())
	private val notices = ChromeMessageChannel(locale = dutch)

	// controls-1/strings-in-app-language
	@Test
	fun dutchControlsAndNoticesKeepAutomaticSkippingWorking() {
		notices.subscribeToNotices(player, strings)
		player.emit(CoreEvents.Mute, MuteChange(muted = true))
		assertEquals("Gedempt", notices.message?.text)
		assertEquals("Pauzeren", strings.pause)
		assertEquals("Volledig scherm", strings.fullscreen)
		assertEquals("Doorspoelen", ChromeTranslations.get(dutch, "plugin.desktop-ui.a11y.seek"))
		assertEquals("Kwaliteit", menuStrings(dutch).quality)
		assertEquals("Er ging iets mis bij het afspelen van dit item", strings.error)
		val chapters = listOf(TvChapter(0.0, "Opening Credits"), TvChapter(90.0, "Episode"))
		val position = SkipPosition(durationSeconds = 600.0, currentSeconds = 20.0, index = 1, playlistSize = 3)
		val tracker = AutoSkipTracker()
		assertEquals(90.0, tracker.targetFor(chapters, position))
		assertEquals(null, tracker.targetFor(chapters, position))
	}

	// controls-2/strings-not-translated
	@Test
	fun dutchSkipButtonsVolumeBackdropAndDevicePickerUseTheAppLanguage() {
		notices.subscribeToNotices(player, strings)
		player.emit(CoreEvents.Volume, VolumeChange(level = 37))
		val shown = listOf(strings.skipIntro, strings.skipOutro, notices.message?.text, strings.loading, strings.cast)
		val expected = listOf("Intro overslaan", "Aftiteling overslaan", "Volume: 37%", "Laden…", "Casten naar apparaat")
		assertEquals(expected, shown)
	}
}
