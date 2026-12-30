// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui.chrome

import kotlinx.coroutines.test.runTest
import tv.nomercy.player.core.player.PlayerPhase
import tv.nomercy.player.core.ports.DynamicRange
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.ui.chrome.menus.autoQualitySubLabel
import tv.nomercy.player.video.ui.chrome.menus.offerableRungs
import tv.nomercy.player.video.ui.tv.tvChromeStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TestTimeSource

class SourceSelectionTest {
	// picture/auto-row-marked
	@Test
	fun autoIsSelectedAgainAfterLeavingAManualQuality() =
		runTest {
			val backend = RecordingVideoBackend()
			val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
			player.setup()

			fun menu() = chromeStateOf(player, player.stateFlow.value, null)

			assertTrue(menu().qualityAuto)
			player.quality(RecordingVideoBackend.LEVELS.last())
			assertFalse(menu().qualityAuto)
			player.quality(null)
			backend.quality(RecordingVideoBackend.LEVELS.first())

			assertTrue(menu().qualityAuto)
			assertEquals("720p SDR", autoQualitySubLabel(menu()))
		}

	// sound-queue/lang-cycle-no-message
	@Test
	fun cyclingAudioNamesTheNewLanguageOnScreen() =
		runTest {
			val backend = RecordingVideoBackend()
			val player = NMVideoPlayer(backend, backend, scope = backgroundScope)
			player.setup()
			val channel = ChromeMessageChannel(TestTimeSource())
			val strings = tvChromeStrings("en")
			channel.subscribeToNotices(player, strings)
			channel.mountedOver(PlayerPhase.PLAYING)

			player.cycleAudioTracks()
			testScheduler.runCurrent()

			assertEquals("nl", player.audioTrack()?.language)
			assertEquals("${strings.language}: Nederlands", channel.message?.text)
		}

	// picture/versions-return
	@Test
	fun returningToAnHdrDisplayRestoresTheHiddenVersionWithoutReloading() {
		val standard = RecordingVideoBackend.LEVELS.first().copy(dynamicRange = DynamicRange.SDR)
		val hdr = RecordingVideoBackend.LEVELS.last().copy(dynamicRange = DynamicRange.HDR10)
		val state = ChromeState(qualityLevels = listOf(standard, hdr))

		assertEquals(listOf(standard), offerableRungs(state.qualityLevels, hdrDisplay = false))
		assertEquals(listOf(standard, hdr), offerableRungs(state.qualityLevels, hdrDisplay = true))
	}
}
