// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import tv.nomercy.player.core.input.PlayerKey
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.chrome.menus.MenuState
import tv.nomercy.player.video.ui.tv.TvChrome
import tv.nomercy.player.video.ui.tv.rememberTvChrome
import kotlin.test.Test
import kotlin.test.assertEquals

// Regression matrix cells for 27c75a8d: the commands outlive recomposition, so
// each host lambda must be read when it is called. The earlier test swapped each
// lambda once; these swap repeatedly, in both directions, and cover the lambda
// the earlier test left out (search subtitles).
@OptIn(ExperimentalTestApi::class)
class HostCallbackMatrixTest {
	// One player for the whole test: a new one per recomposition would rebuild
	// the commands and hide a stale lambda.
	private val player = NMVideoPlayer(RecordingVideoBackend())

	@Test
	fun HCB_01_theTvSearchSubtitlesCallbackIsTheLatestOne() =
		runComposeUiTest {
			val calls = mutableListOf<String>()
			var onSearch: () -> Unit by mutableStateOf({ calls += "first-search" })
			var chrome: TvChrome? = null
			setContent { chrome = rememberTvChrome(player, onSearchSubtitles = onSearch) }
			waitForIdle()

			runOnIdle { onSearch = { calls += "second-search" } }
			waitForIdle()
			runOnIdle { chrome!!.controller.searchSubtitlesOnline() }

			assertEquals(listOf("second-search"), calls)
		}

	@Test
	fun HCB_02_theTvExitCallbackFollowsEverySwapNotJustTheFirst() =
		runComposeUiTest {
			val calls = mutableListOf<String>()
			var onExit: () -> Unit by mutableStateOf({ calls += "one" })
			var chrome: TvChrome? = null
			setContent { chrome = rememberTvChrome(player, onExit = onExit) }
			waitForIdle()

			for (name in listOf("two", "three", "four")) {
				runOnIdle { onExit = { calls += name } }
				waitForIdle()
				runOnIdle { chrome!!.controller.onKey(PlayerKey.Stop) }
			}

			assertEquals(listOf("two", "three", "four"), calls)
		}

	@Test
	fun HCB_03_theEpisodeCallbackReceivesTheArgumentOfTheLatestLambda() =
		runComposeUiTest {
			val calls = mutableListOf<String>()
			var onSelect: (String) -> Unit by mutableStateOf({ calls += "first:$it" })
			var chrome: TvChrome? = null
			setContent { chrome = rememberTvChrome(player, onSelectEpisode = onSelect) }
			waitForIdle()

			runOnIdle { onSelect = { calls += "second:$it" } }
			waitForIdle()
			runOnIdle { chrome!!.controller.chooseEpisode("e9") }

			assertEquals(listOf("second:e9"), calls)
		}

	@Test
	fun HCB_04_theVideoMenuCallbackFollowsEverySwap() =
		runComposeUiTest {
			val calls = mutableListOf<String>()
			var onMenu: (MenuState) -> Unit by mutableStateOf({ calls += "one" })
			var commands: ChromeCommands? = null
			setContent {
				commands =
					rememberVideoCommands(
						player,
						AutoSkipPreference(enabled = false, onChange = {}),
						ClockPreference(showRemaining = false, onChange = {}),
						onMenu,
					)
			}
			waitForIdle()

			for (name in listOf("two", "three")) {
				runOnIdle { onMenu = { calls += name } }
				waitForIdle()
				runOnIdle { commands!!.closeMenu() }
			}

			assertEquals(listOf("two", "three"), calls)
		}

	@Test
	fun HCB_06_allThreeTvCallbacksSwappedTogetherEachReachTheirOwnLatest() =
		runComposeUiTest {
			val calls = mutableListOf<String>()
			var round by mutableStateOf(1)
			var chrome: TvChrome? = null
			setContent {
				val n = round
				chrome =
					rememberTvChrome(
						player,
						onExit = { calls += "exit$n" },
						onSelectEpisode = { calls += "episode$n:$it" },
						onSearchSubtitles = { calls += "search$n" },
					)
			}
			waitForIdle()

			runOnIdle { round = 2 }
			waitForIdle()
			runOnIdle {
				chrome!!.controller.onKey(PlayerKey.Stop)
				chrome!!.controller.chooseEpisode("e1")
				chrome!!.controller.searchSubtitlesOnline()
			}

			assertEquals(listOf("exit2", "episode2:e1", "search2"), calls)
		}

	@Test
	fun HCB_07_aMenuCallbackSwappedAfterTheCommandsWereUsedIsStillTheOneCalled() =
		runComposeUiTest {
			val calls = mutableListOf<String>()
			var onMenu: (MenuState) -> Unit by mutableStateOf({ calls += "one:$it" })
			var commands: ChromeCommands? = null
			setContent {
				commands =
					rememberVideoCommands(
						player,
						AutoSkipPreference(enabled = false, onChange = {}),
						ClockPreference(showRemaining = false, onChange = {}),
						onMenu,
					)
			}
			waitForIdle()
			runOnIdle { commands!!.openSettingsMenu() }

			runOnIdle { onMenu = { calls += "two:$it" } }
			waitForIdle()
			runOnIdle { commands!!.openSubtitleMenu() }

			assertEquals(listOf("one:${MenuState.Main}", "two:${MenuState.Subtitle}"), calls)
		}

	@Test
	fun HCB_05_theAutoSkipAndClockCallbacksFollowASwapBackToAnEarlierLambda() =
		runComposeUiTest {
			val calls = mutableListOf<String>()
			val a: (Boolean) -> Unit = { calls += "a:$it" }
			val b: (Boolean) -> Unit = { calls += "b:$it" }
			val c: (Boolean) -> Unit = { calls += "c:$it" }
			var onAuto: (Boolean) -> Unit by mutableStateOf(c)
			var onClock: (Boolean) -> Unit by mutableStateOf(c)
			var commands: ChromeCommands? = null
			setContent {
				commands =
					rememberVideoCommands(
						player,
						AutoSkipPreference(enabled = false, onChange = onAuto),
						ClockPreference(showRemaining = false, onChange = onClock),
						{},
					)
			}
			waitForIdle()

			runOnIdle {
				onAuto = b
				onClock = b
			}
			waitForIdle()
			runOnIdle {
				onAuto = a
				onClock = a
			}
			waitForIdle()
			runOnIdle {
				commands!!.setAutoSkipChapters(true)
				commands!!.setShowRemaining(true)
			}

			assertEquals(listOf("a:true", "a:true"), calls)
		}
}
