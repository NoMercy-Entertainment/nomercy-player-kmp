// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import tv.nomercy.player.core.device.FormFactor
import tv.nomercy.player.core.events.CoreEvents
import tv.nomercy.player.core.events.SubtitleCue
import tv.nomercy.player.core.player.PlayerConfig
import tv.nomercy.player.video.NMVideoPlayer
import tv.nomercy.player.video.subtitles.SubtitleOverlayPlugin
import tv.nomercy.player.video.ui.chrome.ChromeCapabilities
import tv.nomercy.player.video.ui.chrome.ChromeSlot
import tv.nomercy.player.video.ui.chrome.ChromeSlots
import tv.nomercy.player.video.ui.chrome.ChromeTestItem
import tv.nomercy.player.video.ui.chrome.RecordingVideoBackend
import tv.nomercy.player.video.ui.subtitles.ASS_SUBTITLE_TAG
import kotlin.test.Test

// What a host furnished, and whether each chrome draws it. A television dropped
// every slot and every subtitle without a word: the player played and the signs
// were missing.
@OptIn(ExperimentalTestApi::class)
abstract class NMVideoPlayerViewSlotsGate {
	private fun tagged(tag: String): ChromeSlot = { _, _ -> Box(Modifier.size(SLOT.dp).testTag(tag)) }

	private fun ComposeUiTest.mount(
		formFactor: FormFactor,
		slots: ChromeSlots,
	) {
		val player = NMVideoPlayer(RecordingVideoBackend())
		val overlay = SubtitleOverlayPlugin()

		setContent {
			LaunchedEffect(player) {
				player.setup(PlayerConfig())
				player.addPlugin(overlay)
				player.queue(listOf(ChromeTestItem()))
				player.load(ChromeTestItem())
			}

			Box(Modifier.size(WIDTH.dp, HEIGHT.dp)) {
				NMVideoPlayerView(player, capabilities = ChromeCapabilities(formFactor), slots = slots)
			}
		}
		waitForIdle()

		player.emit(CoreEvents.FirstFrame, Unit)
		overlay.show(listOf(SubtitleCue(text = LINE, plainText = LINE)))
		waitForIdle()
	}

	private fun drawsWhatTheHostFurnished(formFactor: FormFactor) =
		runComposeUiTest {
			mount(
				formFactor,
				ChromeSlots(
					styledSubtitles = tagged(STYLED),
					backdrop = tagged(BACKDROP),
					overlays = tagged(OVERLAYS),
				),
			)

			onAllNodesWithTag(STYLED).assertCountEquals(1)
			onAllNodesWithTag(BACKDROP).assertCountEquals(1)
			onAllNodesWithTag(OVERLAYS).assertCountEquals(1)
			onNodeWithText(LINE).assertExists()
		}

	@Test
	fun aTelevisionDrawsTheSlotsAndTheCues() {
		drawsWhatTheHostFurnished(FormFactor.Tv)
	}

	@Test
	fun aPhoneDrawsTheSlotsAndTheCues() {
		drawsWhatTheHostFurnished(FormFactor.Phone)
	}

	@Test
	fun aTabletDrawsTheSlotsAndTheCues() {
		drawsWhatTheHostFurnished(FormFactor.Tablet)
	}

	@Test
	fun aDesktopDrawsTheSlotsAndTheCues() {
		drawsWhatTheHostFurnished(FormFactor.Desktop)
	}

	// An app that puts its own AssSubtitleLayer over the view furnishes no slot,
	// and the view draws none of its own: each line appears once.
	@Test
	fun withoutASlotNoStyledLayerIsDrawn() =
		runComposeUiTest {
			mount(FormFactor.Tv, ChromeSlots())

			onNodeWithTag(ASS_SUBTITLE_TAG).assertDoesNotExist()
			onAllNodesWithTag(STYLED).assertCountEquals(0)
		}
}

private const val STYLED = "slot-styled"
private const val BACKDROP = "slot-backdrop"
private const val OVERLAYS = "slot-overlays"
private const val LINE = "A line of dialogue"
private const val SLOT = 4
private const val WIDTH = 960
private const val HEIGHT = 540
