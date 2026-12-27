// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import tv.nomercy.player.video.ui.chrome.ChromeControl.ASPECT_RATIO
import tv.nomercy.player.video.ui.chrome.ChromeControl.AUDIO
import tv.nomercy.player.video.ui.chrome.ChromeControl.CHAPTER_NEXT
import tv.nomercy.player.video.ui.chrome.ChromeControl.CHAPTER_PREV
import tv.nomercy.player.video.ui.chrome.ChromeControl.FULLSCREEN
import tv.nomercy.player.video.ui.chrome.ChromeControl.MUTE
import tv.nomercy.player.video.ui.chrome.ChromeControl.NEXT
import tv.nomercy.player.video.ui.chrome.ChromeControl.PIP
import tv.nomercy.player.video.ui.chrome.ChromeControl.PLAY
import tv.nomercy.player.video.ui.chrome.ChromeControl.PLAYLIST
import tv.nomercy.player.video.ui.chrome.ChromeControl.PREVIOUS
import tv.nomercy.player.video.ui.chrome.ChromeControl.QUALITY
import tv.nomercy.player.video.ui.chrome.ChromeControl.SEEK_BACK
import tv.nomercy.player.video.ui.chrome.ChromeControl.SEEK_FORWARD
import tv.nomercy.player.video.ui.chrome.ChromeControl.SETTINGS
import tv.nomercy.player.video.ui.chrome.ChromeControl.SPEED
import tv.nomercy.player.video.ui.chrome.ChromeControl.SUBTITLES
import tv.nomercy.player.video.ui.chrome.ChromeControl.THEATER
import kotlin.test.Test
import kotlin.test.assertEquals

// Every expected row is what the web's own applyAllVisibilityRules (responsive.ts)
// returned for that width, orientation and pointer, with every button switched on.
class WebRankRuleTest {
	@Test
	fun aPointerPlayerInLandscapeDrawsWhatTheWebDraws() =
		assertDrawn(
			portrait = false,
			noHover = false,
			320 to listOf(PLAY),
			321 to listOf(PLAY, FULLSCREEN, SETTINGS),
			480 to CORE,
			481 to CORE + NEXT,
			720 to CORE + STEPS,
			721 to CORE + STEPS + listOf(SEEK_FORWARD, QUALITY, SUBTITLES),
			1024 to CORE + STEPS + MENUS,
			1025 to CORE + STEPS + MENUS + EXTRAS + PLAYLIST,
		)

	@Test
	fun aTouchPlayerInLandscapeDrawsWhatTheWebDraws() =
		assertDrawn(
			portrait = false,
			noHover = true,
			320 to listOf(PLAY, MUTE),
			321 to CORE,
			480 to CORE,
			481 to CORE + STEPS,
			720 to CORE + STEPS,
			721 to CORE + STEPS + MENUS,
			1024 to CORE + STEPS + MENUS,
			1025 to CORE + STEPS + MENUS + EXTRAS + PLAYLIST,
		)

	@Test
	fun aPointerPlayerInPortraitDrawsWhatTheWebDraws() =
		assertDrawn(
			portrait = true,
			noHover = false,
			320 to listOf(PLAY),
			321 to listOf(PLAY, FULLSCREEN, SETTINGS),
			480 to CORE,
			481 to CORE,
			720 to CORE,
			721 to CORE + SEEKS,
			1024 to CORE + SEEKS,
			1025 to CORE + SEEKS + EXTRAS,
		)

	@Test
	fun aTouchPlayerInPortraitDrawsWhatTheWebDraws() =
		assertDrawn(
			portrait = true,
			noHover = true,
			320 to listOf(PLAY, MUTE),
			321 to CORE,
			480 to CORE,
			481 to CORE,
			720 to CORE,
			721 to CORE + SEEKS,
			1024 to CORE + SEEKS,
			1025 to CORE + SEEKS + EXTRAS,
		)

	// The rank is the place in the host's own list, counting the controls that are not drawn.
	@Test
	fun aHiddenControlKeepsItsRank() {
		val priority: List<ChromeControl> = listOf(PLAY, NEXT, FULLSCREEN, SETTINGS, MUTE, SEEK_FORWARD)
		val drawn: List<ChromeControl> =
			visibleControls(
				widthDp = 480,
				noHover = true,
				contentHidden = { it == NEXT },
				enabled = { true },
				priority = priority,
			)

		assertEquals(listOf(PLAY, FULLSCREEN, SETTINGS, MUTE), drawn)
	}

	private fun assertDrawn(
		portrait: Boolean,
		noHover: Boolean,
		vararg rows: Pair<Int, List<ChromeControl>>,
	) {
		val everything: Set<ChromeControl> = CHROME_PRIORITY.toSet()
		val drawn: List<Pair<Int, List<ChromeControl>>> =
			rows.map { (width, _) ->
				width to visibleControlsIn(width, enabled = everything, portrait = portrait, noHover = noHover)
			}

		assertEquals(rows.toList(), drawn)
	}
}

private val CORE: List<ChromeControl> = listOf(PLAY, MUTE, FULLSCREEN, SETTINGS)
private val STEPS: List<ChromeControl> = listOf(NEXT, PREVIOUS, CHAPTER_PREV, CHAPTER_NEXT)
private val MENUS: List<ChromeControl> = listOf(SEEK_FORWARD, QUALITY, SUBTITLES, AUDIO, SEEK_BACK)
private val SEEKS: List<ChromeControl> = listOf(SEEK_FORWARD, SEEK_BACK)
private val EXTRAS: List<ChromeControl> = listOf(THEATER, PIP, SPEED, ASPECT_RATIO)
