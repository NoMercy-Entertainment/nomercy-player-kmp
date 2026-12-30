// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.core.ports.TimeRange
import tv.nomercy.player.testing.FakeVideoBackend
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.chrome.menus.HostMenu
import tv.nomercy.player.video.ui.chrome.menus.MenuState
import tv.nomercy.player.video.ui.chrome.menus.SettingsToggleItem
import tv.nomercy.player.video.ui.chrome.menus.SubtitleMenuAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScreenSettingsTest {
	@Test
	fun menuActionsUseTheirOwnPaneAndTheCurrentPlayer() =
		runTest {
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
			val usual = HostMenu(player, DesktopUiOptions())
			assertTrue(usual.options.settingsItems.isEmpty())
			assertTrue(usual.actions(MenuState.Main).isEmpty())
			assertTrue(usual.actions(MenuState.Subtitle).isEmpty())
			var enabled = false
			val toggle = SettingsToggleItem("skip", { "Skip" }, { enabled }, { enabled = it })
			val selected = mutableListOf<String?>()
			val main = SubtitleMenuAction("details", { "Details" }) { selected.add(it.options().language) }
			val search = SubtitleMenuAction("search", { "Search" }) { selected.add("search") }
			val options =
				DesktopUiOptions(
					settingsItems = listOf(toggle),
					settingsMenuActions = listOf(main),
					subtitleMenuActions = listOf(search),
				)
			val host = HostMenu(player, options)
			host.options.settingsItems
				.single()
				.toggle()
			assertTrue(enabled)
			host.select(host.actions(MenuState.Subtitle).single())
			host.select(host.actions(MenuState.Main).single())
			assertEquals(listOf("search", player.options().language), selected)
			player.dispose()
		}

	@Test
	fun playlistImagesPreferTheMenuBaseAndLeaveAbsoluteUrlsAlone() =
		runTest {
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
			player.setup(PlayerConfig(baseImageUrl = "https://example.com/media/"))
			val usual = HostMenu(player, DesktopUiOptions())
			assertEquals("https://example.com/media/art.jpg", usual.imageUrl("art.jpg"))
			val host = HostMenu(player, DesktopUiOptions(imageBaseUrl = "https://example.com/images/"))
			assertEquals("https://example.com/images/art.jpg", host.imageUrl("art.jpg"))
			assertEquals("https://example.com/art.jpg", host.imageUrl("https://example.com/art.jpg"))
			player.dispose()
		}

	@Test
	fun aHostCanHideOneDirectionWithoutLosingTheOther() {
		val defaults = DesktopUiButtonOptions()
		val buttons =
			DesktopUiButtonOptions(
				play = false,
				mute = false,
				next = false,
				previous = true,
				chapterNext = false,
				chapterPrev = true,
				pip = true,
			)
		val hidden = listOf(ChromeControl.PLAY, ChromeControl.MUTE, ChromeControl.NEXT, ChromeControl.CHAPTER_NEXT)
		for (control in hidden) {
			assertTrue(defaults.allows(control))
			assertFalse(buttons.allows(control))
		}
		assertFalse(defaults.allows(ChromeControl.PIP))
		assertTrue(buttons.allows(ChromeControl.PIP))
		assertTrue(buttons.allows(ChromeControl.PREVIOUS))
		assertTrue(buttons.allows(ChromeControl.CHAPTER_PREV))
		assertTrue(buttons.allows(ChromeControl.VOLUME))
		assertFalse(buttons.copy(previous = false).allows(ChromeControl.PREVIOUS))
		assertFalse(buttons.copy(chapterPrev = false).allows(ChromeControl.CHAPTER_PREV))
	}

	@Test
	fun explicitBandsOverrideTheThreeCollapseStages() {
		val usual = DesktopUiOptions()
		assertEquals(CHROME_BREAKPOINTS, usual.resolvedBreakpoints())
		val narrow = usual.copy(collapseStages = listOf(0, 1, 2))
		assertEquals(listOf(1, 0, 1, 2), narrow.resolvedBreakpoints().take(4).map { it.hideAfterRank })
		val custom = narrow.copy(breakpoints = listOf(ChromeBreakpoint("single", 320, 0)))
		val controls = visibleControls(widthDp = 900, breakpoints = custom.resolvedBreakpoints())
		assertEquals(listOf(ChromeControl.PLAY), controls)
	}

	@Test
	fun tapThresholdPreservesTheDeviceWindowUntilOverridden() {
		assertEquals(400L, TouchZonesOptions().doubleTapTimeout(400L))
		assertEquals(150L, TouchZonesOptions(doubleTapThreshold = 150L).doubleTapTimeout(400L))
		val options = TouchZonesOptions(doubleTapThresholdMs = 125L)
		assertEquals(options.doubleTapThreshold, options.doubleTapThresholdMs)
		assertEquals(125L, options.doubleTapTimeout(400L))
	}

	@Test
	fun aShortMessageExpiresAtTheChosenTime() {
		val usual = ChromeMessageChannel()
		usual.timed("Volume")
		assertEquals(1_200.0, usual.expiresAfterMs)
		val channel = ChromeMessageChannel(settings = PlayerConfig(messageMs = 800L))
		channel.timed("Volume")
		assertEquals(800.0, channel.expiresAfterMs)
	}

	@Test
	fun theSkipPromptExpiresWithoutWaitingForAnotherFrame() =
		runTest {
			assertEquals(10_000L, PlayerConfig().skipPromptMs)
			val prompt = SkipWindow()
			launch { prompt.expire(PlayerConfig(skipPromptMs = 500L)) }
			delay(499L)
			assertTrue(prompt.visible)
			delay(2L)
			assertFalse(prompt.visible)
		}

	@Test
	fun theLiveClockShowsLagOnlyBeyondTheChosenThreshold() =
		runTest {
			val backend =
				object : FakeVideoBackend() {
					override fun seekableRanges(): List<TimeRange> = listOf(TimeRange(20.0, 100.0))
				}
			backend.live = true
			val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
			assertEquals(10.0, PlayerConfig().liveBehindSeconds)
			player.setup(PlayerConfig(liveBehindSeconds = 5.0))
			assertEquals(null, player.liveLag(95.0))
			assertEquals(6.0, player.liveLag(94.0))
			assertEquals("-0:06", remainingReadout(ChromeState(liveLagSeconds = 6.0)))
			backend.live = false
			assertEquals(null, player.liveLag(94.0))
			player.dispose()
		}

	@Test
	fun touchAndPointerReadTheSetupControls() =
		runTest {
			val backend = FakeVideoBackend()
			val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
			player.setup(PlayerConfig(disableClickToPause = true, volumeStep = 12))
			val screen = chromeStateOf(player, player.stateFlow.value, item = null)
			assertTrue(screen.disableClickToPause)
			assertEquals(12, screen.volumeStep)
			player.dispose()
		}
}
